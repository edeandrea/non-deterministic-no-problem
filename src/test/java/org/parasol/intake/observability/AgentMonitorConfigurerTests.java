package org.parasol.intake.observability;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;
import org.parasol.intake.IntakeFlowTestBase;
import org.parasol.intake.agent.ClaimsMailboxAgent;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkiverse.aitelemetry.langfuse.otel.LangfuseSpanProcessor;

@QuarkusTest
class AgentMonitorConfigurerTests extends IntakeFlowTestBase {
	@Inject
	ClaimsMailboxAgent agent;

	@Inject
	Instance<LangfuseSpanProcessor> langfuseSpanProcessor;

	@Test
	void theAgentMonitorRetainsNothingOutsideDevMode() {
		var claim = createClaim(SENDER, COMPLETE_DETAILS)
			.claim();
		this.scenario.awaitWaitingRun(claim.id);

		var monitor = this.agent.agentMonitor();
		assertThat(monitor.ongoingExecutions()).isEmpty();
		assertThat(monitor.successfulExecutions()).isEmpty();
		assertThat(monitor.failedExecutions()).isEmpty();
	}

	@Test
	void testsDoNotExportSpansToLangfuse() {
		assertThat(this.langfuseSpanProcessor.isUnsatisfied()).isTrue();
	}
}
