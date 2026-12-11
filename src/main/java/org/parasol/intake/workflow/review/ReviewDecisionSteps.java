package org.parasol.intake.workflow.review;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.parasol.claim.model.Claim;
import org.parasol.claim.model.ClaimCorrespondence;
import org.parasol.claim.model.ClaimImage;
import org.parasol.claim.model.IntakeClaimStatus;
import org.parasol.intake.MissingItem;
import org.parasol.intake.model.ClaimIntakeState;
import org.parasol.intake.model.IntakeRun;
import org.parasol.intake.model.ReviewDecided;
import org.parasol.intake.model.ReviewOutcome;
import org.parasol.intake.observability.FailureOutcome;
import org.parasol.intake.observability.FailureStage;
import org.parasol.intake.observability.IntakeActivities;
import org.parasol.intake.observability.IntakeActivity.ClaimCompleted;
import org.parasol.intake.observability.IntakeActivity.ClaimStatusChanged;
import org.parasol.intake.observability.IntakeActivity.IntakeFailed;
import org.parasol.intake.observability.IntakeActivity.ReviewDecisionApplied;
import org.parasol.intake.observability.ReviewAgreement;
import org.parasol.intake.reply.IntakeReplySender;
import org.parasol.intake.reply.IntakeTemplates;
import org.parasol.intake.reply.ThreadingHeaders;

import io.quarkus.logging.Log;
import io.quarkus.mailer.MailTemplate.MailTemplateInstance;

import cloud.openworkflow.sdk.impl.WorkflowError;
import cloud.openworkflow.sdk.impl.WorkflowException;

/**
 * The workflow's steps after a reviewer's decision, and the review wait's check that a decision is for its run. They make
 * no LLM call.
 * <p>
 *   Each commits the reviewed values and the status change together, then sends the email, so a send that fails after the
 *   commit only logs a problem (the claim has moved on; a retry would mean a second email). A fault before the commit puts
 *   the claim back for the reviewer to retry, with none of the reviewed values set: {@link #restoreReview}.
 * </p>
 * <p>
 *   <b>This is the one hole in the intake's "every submission gets a reply" rule, and it is deliberate.</b> When the send
 *   fails here the decision stands and <em>the customer is told nothing at all</em> — the failure is only an ERROR log and a
 *   {@code claim.intake.failures{stage=reply,outcome=recovered}} count. Retrying would answer a customer twice, since every
 *   send mints a fresh {@code Message-ID} and nothing deduplicates them. Watch that counter rather than assuming the reply
 *   went out.
 * </p>
 */
@ApplicationScoped
public class ReviewDecisionSteps {
	/**
	 * The error type of a decision that couldn't be applied. The flow catches it and puts the claim back in review.
	 */
	public static final String DECISION_FAILED = "https://parasol.org/errors/intake-decision-failed";

	private final IntakeReplySender sender;
	private final IntakeActivities activities;

	ReviewDecisionSteps(IntakeReplySender sender, IntakeActivities activities) {
		this.sender = sender;
		this.activities = activities;
	}

	public AfterDecision markInProcess(ReviewDecided decided, IntakeRun run, String runId) {
		var claim = committing(() -> applyReady(decided, runId));

		sendAfterCommit(run, claim, IntakeTemplates.claimInProcess(Optional.ofNullable(claim.clientName()), claim.claimNumber()));

		return AfterDecision.END;
	}

	public AfterDecision markPendingInformation(ReviewDecided decided, IntakeRun run, String runId) {
		var claim = committing(() -> applyNeedsInformation(decided, runId));

		var items = decided.decision().missingItems().isEmpty()
			? List.<MissingItem>of()
			: List.copyOf(EnumSet.copyOf(decided.decision().missingItems()));

		sendAfterCommit(run, claim,
			IntakeTemplates.missingInformation(Optional.ofNullable(claim.clientName()), claim.claimNumber(), items, claim.hasPhotos(), List.of()));

		return AfterDecision.END;
	}

	// Non-private and non-final, so the transaction interceptor applies to the call from this class
	@Transactional(TxType.REQUIRES_NEW)
	public Snapshot applyReady(ReviewDecided decided, String runId) {
		var intake = stateBeingDecided(decided, runId);
		// Before applyTo changes the claim, so it still holds what the agents produced (and any replies merged into it)
		var agreement = decided.decision().fields().changes(intake.claim) ? ReviewAgreement.OVERRIDDEN : ReviewAgreement.AGREED;
		decided.decision().fields().applyTo(intake.claim);
		intake.claim.status = IntakeClaimStatus.IN_PROCESS.label();
		intake.decidingRunId = null;
		intake.requestedItems = new HashSet<>();

		recordDecision(ReviewOutcome.READY, IntakeClaimStatus.IN_PROCESS, agreement, intake);
		recordCompletion(intake.claim);
		// After recordDecision, which reads it for the review's duration
		intake.reviewOpenedAt = null;

		return snapshot(intake);
	}

	// Non-private and non-final, so the transaction interceptor applies to the call from this class. Package-private: only
	// markPendingInformation calls it
	@Transactional(TxType.REQUIRES_NEW)
	Snapshot applyNeedsInformation(ReviewDecided decided, String runId) {
		var intake = stateBeingDecided(decided, runId);
		decided.decision().fields().applyTo(intake.claim);
		intake.claim.status = IntakeClaimStatus.PENDING_INFORMATION.label();
		intake.decidingRunId = null;
		intake.requestedItems = new HashSet<>(decided.decision().missingItems());

		// The agents judged the claim complete, so asking the customer for more disagrees with them
		recordDecision(ReviewOutcome.NEEDS_INFORMATION, IntakeClaimStatus.PENDING_INFORMATION, ReviewAgreement.OVERRIDDEN, intake);
		// After recordDecision, which reads it for the review's duration
		intake.reviewOpenedAt = null;

		return snapshot(intake);
	}

	/**
	 * Whether a decision is for a run: the run must be the claim's review run (waiting, or claimed by the reviewer) and the
	 * claim still {@code Pending Review}. The flow's review wait uses it to ignore decisions for other runs.
	 *
	 * @param claimId the claim the decision names
	 * @param runId the run that's waiting
	 * @return {@code true} if the decision is for that run
	 */
	@Transactional(TxType.REQUIRES_NEW)
	public boolean isDecisionFor(long claimId, String runId) {
		return ClaimIntakeState.findForClaim(claimId)
			.filter(state -> runId.equals(state.decidingRunId) || runId.equals(state.reviewRunId))
			.filter(state -> IntakeClaimStatus.PENDING_REVIEW.label().equals(state.claim.status))
			.isPresent();
	}

	// Flow's try/catch only catches a WorkflowException, never a plain Java exception, so a fault before the commit is
	// rethrown as one, with a type the flow's catch names
	private Snapshot committing(Supplier<Snapshot> commit) {
		try {
			return commit.get();
		}
		catch (RuntimeException e) {
			recordFailure(e);

			throw new WorkflowException(WorkflowError.error(DECISION_FAILED, 500).title("The decision couldn't be applied").details(e.getMessage()).build(), e);
		}
	}

	/**
	 * Records that a run is about to wait for its claim's review, so the review can accept a decision. It does nothing if the run no longer
	 * owns a review (a reply superseded it, or a reviewer has claimed it). The run's event consumer registers a moment after this, which
	 * is why a decision is queued and republished until the run takes it.
	 *
	 * @param runId the run that's about to wait
	 */
	// Non-private and non-final, so the transaction interceptor applies to the call from the flow's task
	@Transactional(TxType.REQUIRES_NEW)
	public void awaitReview(String runId) {
		ClaimIntakeState.<ClaimIntakeState>find("reviewRunId", runId)
			.firstResultOptional()
			.ifPresent(intake -> intake.reviewWaitingRunId = runId);
	}

	/**
	 * Puts a claim back in review after a fault in a decision step, so the reviewer can decide again and the same run waits
	 * again. If the claim's status has already changed there's nothing to put back: it only logs.
	 */
	public AfterDecision restoreReview(String runId) {
		var restored = putBackInReview(runId);

		restored.ifPresentOrElse(
			number -> Log.warnf("A decision step failed for claim %s: it's back in review and run %s waits for the next decision", number, runId),
			() -> Log.errorf("A decision step failed for run %s after the claim's status changed: nothing to put back", runId));

		return restored.isPresent() ? AfterDecision.WAIT_AGAIN : AfterDecision.END;
	}

	// Committed before restoreReview logs that the claim is back in review
	// Non-private and non-final, so the transaction interceptor applies to the call from this class
	@Transactional(TxType.REQUIRES_NEW)
	Optional<String> putBackInReview(String runId) {
		return ClaimIntakeState.<ClaimIntakeState>find("decidingRunId", runId)
			.firstResultOptional()
			.filter(intake -> IntakeClaimStatus.PENDING_REVIEW.label().equals(intake.claim.status))
			.map(intake -> {
				intake.reviewRunId = intake.decidingRunId;
				intake.decidingRunId = null;

				return intake.claim.claimNumber;
			});
	}

	private static ClaimIntakeState stateBeingDecided(ReviewDecided decided, String runId) {
		return ClaimIntakeState.findForClaim(decided.claimId())
			.filter(intake -> runId.equals(intake.decidingRunId))
			.filter(intake -> IntakeClaimStatus.PENDING_REVIEW.label().equals(intake.claim.status))
			.orElseThrow(() -> new IllegalStateException("Claim %d isn't being decided by run %s".formatted(decided.claimId(), runId)));
	}

	private static Snapshot snapshot(ClaimIntakeState intake) {
		var claim = intake.claim;

		return new Snapshot(claim.claimNumber, claim.clientName, claim.emailAddress, claim.subject, ClaimImage.count("claim", claim) > 0);
	}

	// Published inside the decision's transaction and observed after it commits, so a rolled-back decision counts nothing
	private void recordDecision(ReviewOutcome decision, IntakeClaimStatus status, ReviewAgreement agreement, ClaimIntakeState intake) {
		this.activities.publish(new ClaimStatusChanged(status));
		this.activities.publish(new ReviewDecisionApplied(decision, agreement, Optional.ofNullable(intake.reviewOpenedAt).map(openedAt -> Duration.between(openedAt, Instant.now()))));
	}

	private void recordCompletion(Claim claim) {
		ClaimCorrespondence.findFirstInboundReceivedAt(claim)
			.ifPresent(first -> this.activities.publish(new ClaimCompleted(Duration.between(first, Instant.now()), ClaimCorrespondence.countInboundForClaim(claim))));
	}

	private void sendAfterCommit(IntakeRun run, Snapshot claim, MailTemplateInstance template) {
		try {
			this.sender.sendTemplateReply(template, claim.emailAddress(), claim.subject(), claim.claimNumber(), ThreadingHeaders.replyingTo(run.messageId()));
		}
		catch (RuntimeException e) {
			Log.errorf(e, "The decision for claim %s was applied, but its email couldn't be sent", claim.claimNumber());
			recordFailure(e);
		}
	}

	// Neither failure reaches IntakeFailureHandler, because the run carries on
	private void recordFailure(RuntimeException failure) {
		this.activities.publish(new IntakeFailed(FailureStage.of(failure), failure.getClass().getSimpleName(), FailureOutcome.RECOVERED));
	}

	public record Snapshot(String claimNumber, String clientName, String emailAddress, String subject, boolean hasPhotos) {
	}
}
