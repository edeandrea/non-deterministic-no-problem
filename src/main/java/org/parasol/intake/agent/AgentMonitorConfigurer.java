package org.parasol.intake.agent;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;

import io.quarkus.logging.Log;
import io.quarkus.runtime.LaunchMode;
import io.quarkus.runtime.StartupEvent;

@ApplicationScoped
class AgentMonitorConfigurer {
	private final ClaimsMailboxAgent agent;

	AgentMonitorConfigurer(ClaimsMailboxAgent agent) {
		this.agent = agent;
	}

	// Configure retention before the inbox watcher can dispatch the first email.
	void configureMonitorRetention(@Observes @Priority(Interceptor.Priority.APPLICATION) StartupEvent event) {
		if (LaunchMode.current() != LaunchMode.DEVELOPMENT) {
			this.agent.agentMonitor()
				.setMaxRetainedSessions(0);
			Log.debug("The claims mailbox agent's monitor retains no completed executions");
		}
	}
}