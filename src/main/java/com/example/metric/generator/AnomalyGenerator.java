package com.example.metric.generator;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Metriken mit absichtlich eingebauten Fehlern. Jede steht im Katalog mit dem Befund, den ein Analysator
 * finden sollte.
 */
public class AnomalyGenerator {

	static final String UNBOUNDED_PATH = "gen.anomaly.unbounded.path";
	static final String WRONG_BUCKETS = "gen.anomaly.wrong.buckets";
	static final String CONSTANT = "gen.anomaly.constant";
	static final String NEVER_INCREMENTED = "gen.anomaly.never.incremented";
	static final String MIXED_CASE = "gen.anomaly.mixed.case";
	static final String COUNTER_AS_GAUGE = "gen.anomaly.counter.as.gauge";
	static final String UNIT_MISMATCH = "gen.anomaly.latency";
	static final String EMPTY_LABEL = "gen.anomaly.empty.label";

	static final Duration[] WRONG_SLO = { Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(10),
			Duration.ofMinutes(30) };

	static final List<String> MIXED_METHODS = List.of("GET", "get", "Get", "POST", "post");

	private final MeterRegistry registry;

	private final Topology topology;

	private final int maxUnboundedPaths;

	private final AtomicLong total = new AtomicLong();

	private final AtomicLong latencyMs = new AtomicLong();

	private int unboundedPaths;

	public AnomalyGenerator(MeterRegistry registry, Topology topology, GeneratorProperties props) {
		this.registry = registry;
		this.topology = topology;
		this.maxUnboundedPaths = props.maxUnboundedPaths();
		if (!props.anomalies()) {
			return;
		}

		Gauge.builder(CONSTANT, () -> 42).description("Wert ändert sich nie").register(registry);
		Gauge.builder(COUNTER_AS_GAUGE, total, AtomicLong::get)
			.description("Steigt nur, ist aber als Gauge angelegt")
			.register(registry);
		Gauge.builder(UNIT_MISMATCH, latencyMs, AtomicLong::get)
			.description("Latenz in Millisekunden, ohne Einheit im Namen")
			.register(registry);
		for (String service : topology.services()) {
			Counter.builder(NEVER_INCREMENTED)
				.description("Wird angelegt, aber nie erhöht")
				.tags("service", service)
				.register(registry);
		}
	}

	void tick(Random rnd) {
		total.addAndGet(10 + rnd.nextInt(100));
		latencyMs.set(20 + rnd.nextInt(200));

		// Rohe Pfade mit IDs statt Template: Serienzahl wächst bis zur Obergrenze
		int newPaths = Math.min(5 + rnd.nextInt(10), maxUnboundedPaths - unboundedPaths);
		for (int i = 0; i < newPaths; i++) {
			unboundedPaths++;
			Counter.builder(UNBOUNDED_PATH)
				.description("Pfad mit eingesetzter ID als Label")
				.tags("path", "/api/v1/orders/" + (100000 + unboundedPaths * 7919L % 900000))
				.register(registry)
				.increment();
		}

		// Werte im Millisekundenbereich, Buckets in Minuten: alles landet im ersten Bucket
		Timer wrong = Timer.builder(WRONG_BUCKETS)
			.description("Bucket-Grenzen passen nicht zum Wertebereich")
			.serviceLevelObjectives(WRONG_SLO)
			.register(registry);
		for (int i = 0; i < 20; i++) {
			wrong.record(Duration.ofMillis(1 + rnd.nextInt(50)));
		}

		for (String method : MIXED_METHODS) {
			Counter.builder(MIXED_CASE)
				.description("Gleicher Wert in unterschiedlicher Schreibweise")
				.tags("method", method)
				.register(registry)
				.increment(rnd.nextInt(5));
		}

		for (String service : topology.services()) {
			Counter.builder(EMPTY_LABEL)
				.description("Label tenant ist meistens leer")
				.tags("service", service, "tenant", rnd.nextDouble() < 0.8 ? "" : "tenant-" + rnd.nextInt(3))
				.register(registry)
				.increment();
		}
	}

	int unboundedPaths() {
		return unboundedPaths;
	}

}
