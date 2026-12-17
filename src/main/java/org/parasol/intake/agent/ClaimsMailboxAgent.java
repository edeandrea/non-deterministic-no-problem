package org.parasol.intake.agent;

import java.util.Collection;

import org.parasol.intake.MissingItem;
import org.parasol.intake.agent.extraction.ClaimExtractionWorkflow;
import org.parasol.intake.agent.triage.ClaimStatusTools;
import org.parasol.intake.agent.triage.EmailClassifierAgent;
import org.parasol.intake.model.ClassifiedOutcome;
import org.parasol.intake.model.EmailType;
import org.parasol.intake.model.IncidentDetails;
import org.parasol.intake.model.IntakeOutcome;
import org.parasol.intake.model.MatchedClaim;

import dev.langchain4j.agentic.agent.ErrorContext;
import dev.langchain4j.agentic.agent.ErrorRecoveryResult;
import dev.langchain4j.agentic.declarative.BeforeCall;
import dev.langchain4j.agentic.declarative.ErrorHandler;
import dev.langchain4j.agentic.declarative.Output;
import dev.langchain4j.agentic.declarative.SequenceAgent;
import dev.langchain4j.agentic.observability.MonitoredAgent;
import dev.langchain4j.agentic.scope.AgenticScope;
import dev.langchain4j.invocation.InvocationParameters;

/**
 * The intake's root agent and its only entry point: classifies an email, then routes it on the matched claim first.
 * <p>
 * It has no side effects and never pauses: the intake workflow (task 08) runs it as one step and does all
 * persistence, mail and folder moves. There's no {@code @MemoryId}: every agent is stateless, and the history comes in
 * as arguments.
 * <p>
 * The monitor records agent inputs and outputs for the agentic Dev UI. These include claim correspondence,
 * so {@link AgentMonitorConfigurer} disables retention of completed executions outside dev mode.
 * </p>
 */
public interface ClaimsMailboxAgent extends MonitoredAgent {
	/**
	 * Decides what to do with an inbound email.
	 *
	 * @param correspondence the email, or a matched claim's combined correspondence (newest reply marked), capped by
	 * the caller
	 * @param matchedClaim the claim matched in code, or {@link MatchedClaim#none()}; never {@code null} (the agentic
	 * scope treats {@code null} as missing)
	 * @param extractedSoFar the fields extracted on earlier runs; all {@code null} for a new claim, never {@code null}
	 * itself
	 * @param requestedItems what we last asked the customer for, including reviewer-checked items; empty if nothing
	 * @param sentDate the newest email's sent date as an ISO {@code yyyy-MM-dd} string
	 * @return the outcome, with the label the classifier gave the email
	 */
	// name: the agent's gen_ai.agent.name, the kebab-case of its class like every intake agent (quarkus-flow 1.4.0 falls back to the method name)
	@SequenceAgent(name = "claims-mailbox-agent", outputKey = "classifiedOutcome", subAgents = {
		EmailClassifierAgent.class,
		EmailRouter.class
	})
	ClassifiedOutcome process(
		String correspondence,
		MatchedClaim matchedClaim,
		IncidentDetails extractedSoFar,
		Collection<MissingItem> requestedItems,
		String sentDate);

	/**
	 * Scopes the follow-up agent's status tool to the matched claim, so the model can't pick another claim: the parameters go
	 * into the scope's execution context, where langchain4j-agentic reads an agent's {@code InvocationParameters} from, never
	 * into a prompt.
	 *
	 * @param agenticScope the root's scope, already holding the root's arguments
	 */
	@BeforeCall
	static void scopeStatusToolToMatchedClaim(AgenticScope agenticScope) {
		agenticScope.writeExecutionContext(InvocationParameters.class, ClaimStatusTools.scopedTo((MatchedClaim) agenticScope.readState("matchedClaim")));
	}

	/**
	 * Pairs the router's outcome with the classifier's label. It reads the scope, whose keys are the sub-agents' output keys: the
	 * root's own output key can't be the router's, or one scope key would hold two types.
	 *
	 * @param agenticScope the root's scope
	 * @return the outcome and the label
	 */
	@Output
	static ClassifiedOutcome classify(AgenticScope agenticScope) {
		return new ClassifiedOutcome((EmailType) agenticScope.readState("emailType"), (IntakeOutcome) agenticScope.readState("intakeOutcome"));
	}

	/**
	 * Treats an incident date or time the model never corrected as missing, as {@link ClaimExtractionWorkflow} does on
	 * its own.
	 * <p>
	 * The root installs the error handler for the shared scope. When extraction runs as a sub-agent, only this
	 * explicit call reaches its fallback. Direct extraction installs its own handler.
	 *
	 * @param errorContext the failed agent and its exception
	 * @return the fallback details, or rethrow
	 */
	@ErrorHandler
	static ErrorRecoveryResult treatUncorrectedDatesAsMissing(ErrorContext errorContext) {
		return ClaimExtractionWorkflow.treatUncorrectedDatesAsMissing(errorContext);
	}
}
