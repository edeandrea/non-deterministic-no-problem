package org.parasol.intake.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class DashboardTimerFilterTests {
	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

	@BeforeEach
	void registerDashboardTimerFilter() {
		this.registry.config()
			.meterFilter(new DashboardTimerFilter());
	}

	@AfterEach
	void closeMeterRegistry() {
		this.registry.close();
	}

	@Test
	void dashboardTimersHaveFiniteBucketsForCallsAndLongReviewWaits() {
		for (var name : List.of("gen_ai.client.operation.duration", "langchain4j.aiservices.timed")) {
			assertThat(bucketBoundariesInSeconds(this.registry.timer(name)))
				.as(name)
				.containsSequence(0.01, 0.05, 0.1)
				.contains(1.0, 60.0, 600.0);
		}
		assertThat(bucketBoundariesInSeconds(this.registry.timer("quarkus.flow.workflow.duration")))
			.contains(1.0, 60.0, 3600.0, 86400.0, 604800.0);
		assertThat(bucketBoundariesInSeconds(this.registry.timer("quarkus.flow.task.duration")))
			.isEmpty();
	}

	@Test
	void explicitTimerBoundariesTakePrecedence() {
		var timer = Timer.builder("gen_ai.client.operation.duration")
			.serviceLevelObjectives(Duration.ofSeconds(2))
			.register(this.registry);

		assertThat(bucketBoundariesInSeconds(timer))
			.containsExactly(2.0);
	}

	private static List<Double> bucketBoundariesInSeconds(Timer timer) {
		return Arrays.stream(timer.takeSnapshot().histogramCounts())
			.map(count -> count.bucket(TimeUnit.SECONDS))
			.toList();
	}
}