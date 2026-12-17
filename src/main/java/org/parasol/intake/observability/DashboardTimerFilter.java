package org.parasol.intake.observability;

import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import jakarta.inject.Singleton;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;

// The Parasol AI and Claim Intake dashboards use Prometheus histogram_quantile to estimate p50 and p95.
// By default the Micrometer OpenTelemetry bridge exports only the +Inf bucket for these extension timers,
// so Prometheus cannot estimate either percentile. Supply finite buckets only for the timers those panels query.
@Singleton
class DashboardTimerFilter implements MeterFilter {
	private static final DistributionStatisticConfig AI_CALLS = timerBuckets(TimeUnit.MILLISECONDS,
		10, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 30000, 60000, 120000, 300000, 600000);
	// A workflow can finish immediately or wait days for review.
	private static final DistributionStatisticConfig WORKFLOWS = timerBuckets(TimeUnit.SECONDS,
		1, 5, 15, 30, 60, 300, 900, 3600, 4 * 3600, 86400, 3 * 86400, 7 * 86400);

	@Override
	public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
		// Micrometer gives the receiver of merge() precedence, so a timer's own boundaries win.
		return switch (id.getName()) {
			case "gen_ai.client.operation.duration", "langchain4j.aiservices.timed" -> config.merge(AI_CALLS);
			case "quarkus.flow.workflow.duration" -> config.merge(WORKFLOWS);
			default -> config;
		};
	}

	private static DistributionStatisticConfig timerBuckets(TimeUnit unit, long... values) {
		// Micrometer expects timer boundaries in nanoseconds. The bridge exports the durations in seconds.
		var boundaries = LongStream.of(values)
			.mapToDouble(unit::toNanos)
			.toArray();
		return DistributionStatisticConfig.builder()
			.serviceLevelObjectives(boundaries)
			.build();
	}
}