package com.example.metric.generator;

import static com.example.metric.generator.Topology.CACHES;
import static com.example.metric.generator.Topology.CHANNELS;
import static com.example.metric.generator.Topology.CONTENT_TYPES;
import static com.example.metric.generator.Topology.COUNTRIES;
import static com.example.metric.generator.Topology.CURRENCY;
import static com.example.metric.generator.Topology.DB_OPERATIONS;
import static com.example.metric.generator.Topology.DIRECTIONS;
import static com.example.metric.generator.Topology.EXCEPTIONS;
import static com.example.metric.generator.Topology.JOBS;
import static com.example.metric.generator.Topology.ORDER_STATUSES;
import static com.example.metric.generator.Topology.OUTCOMES;
import static com.example.metric.generator.Topology.PAYMENT_METHODS;
import static com.example.metric.generator.Topology.POOL_STATES;
import static com.example.metric.generator.Topology.PRIORITIES;
import static com.example.metric.generator.Topology.QUEUES;
import static com.example.metric.generator.Topology.STATUSES;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.LongTaskTimer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;

import org.springframework.scheduling.annotation.Scheduled;

/**
 * Erzeugt eine große Menge realistisch aussehender Metriken: Timer mit festen und automatischen Buckets,
 * Summaries mit Quantilen, Gauges, Function-Counter, Long-Task-Timer und Counter mit vielen Labels.
 * Fehlerhafte Metriken für den Analysator kommen aus {@link AnomalyGenerator}.
 */
public class MetricGenerator {

	// Metriknamen in Micrometer-Schreibweise, der Katalog nutzt dieselben Konstanten
	static final String HTTP = "gen.http.server.requests";
	static final String DB = "gen.db.query.duration";
	static final String PAYLOAD = "gen.payload.size";
	static final String CLIENT = "gen.client.request.duration";
	static final String QUEUE = "gen.queue.depth";
	static final String POOL = "gen.pool.connections";
	static final String ORDERS = "gen.business.orders";
	static final String ERRORS = "gen.errors";
	static final String CACHE = "gen.cache.requests";
	static final String JOBS_ACTIVE = "gen.jobs.active";
	static final String LOGINS = "gen.user.logins";
	static final String BUILD_INFO = "gen.build.info";

	static final Duration[] HTTP_SLO = millis(5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000);

	static final double[] PAYLOAD_SLO = { 256, 1024, 4096, 16384, 65536, 262144, 1048576, 4194304 };

	static final double[] CLIENT_PERCENTILES = { 0.5, 0.9, 0.95, 0.99 };

	static final int POOL_SIZE = 20;

	private final MeterRegistry registry;

	private final Topology topology;

	private final GeneratorProperties props;

	private final AnomalyGenerator anomalies;

	private final Random rnd;

	private final Map<String, AtomicLong> gaugeValues = new HashMap<>();

	private final Map<String, AtomicLong[]> cacheCounts = new HashMap<>();

	private final List<RunningJob> runningJobs = new ArrayList<>();

	private long tick;

	private record RunningJob(LongTaskTimer.Sample sample, long endTick) {
	}

	public MetricGenerator(MeterRegistry registry, Topology topology, GeneratorProperties props,
			AnomalyGenerator anomalies) {
		this.registry = registry;
		this.topology = topology;
		this.props = props;
		this.anomalies = anomalies;
		this.rnd = new Random(props.seed());
		registerAll();
	}

	private static Duration[] millis(long... values) {
		Duration[] result = new Duration[values.length];
		for (int i = 0; i < values.length; i++) {
			result[i] = Duration.ofMillis(values[i]);
		}
		return result;
	}

	/** Alle Serien mit fester Kardinalität sofort anlegen, damit die Serienzahl von Anfang an stimmt. */
	private void registerAll() {
		Gauge.builder(BUILD_INFO, () -> 1)
			.description("Build-Informationen als Info-Metrik, Wert immer 1")
			.tags("version", "0.0.1-SNAPSHOT", "java_version", Runtime.version().toString(), "seed",
					Long.toString(props.seed()))
			.register(registry);

		for (String service : topology.services()) {
			for (Topology.Endpoint endpoint : topology.endpoints()) {
				for (String status : STATUSES) {
					for (Topology.Pod pod : topology.pods(service)) {
						httpTimer(service, endpoint, status, pod);
					}
				}
			}
			for (String table : topology.tables(service)) {
				for (String operation : DB_OPERATIONS) {
					dbTimer(service, operation, table);
				}
			}
			for (String direction : DIRECTIONS) {
				for (String contentType : CONTENT_TYPES) {
					payloadSummary(service, direction, contentType);
				}
			}
			for (String target : topology.services()) {
				if (!target.equals(service)) {
					for (String outcome : OUTCOMES) {
						clientTimer(service, target, outcome);
					}
				}
			}
			for (String state : POOL_STATES) {
				gauge(POOL, "Verbindungen im Connection-Pool", Tags.of("service", service, "state", state),
						state.equals("idle") ? POOL_SIZE : 0);
			}
		}

		for (String queue : QUEUES) {
			for (String priority : PRIORITIES) {
				for (String region : topology.regions()) {
					gauge(QUEUE, "Nachrichten in der Queue",
							Tags.of("queue", queue, "priority", priority, "region", region), rnd.nextInt(50));
				}
			}
		}

		for (String country : COUNTRIES) {
			for (String method : PAYMENT_METHODS) {
				for (String channel : CHANNELS) {
					for (String status : ORDER_STATUSES) {
						orderCounter(country, method, channel, status);
					}
				}
			}
		}

		for (String cache : CACHES) {
			AtomicLong[] counts = { new AtomicLong(), new AtomicLong() };
			cacheCounts.put(cache, counts);
			FunctionCounter.builder(CACHE, counts[0], AtomicLong::get)
				.description("Cache-Zugriffe")
				.tags("cache", cache, "result", "hit")
				.register(registry);
			FunctionCounter.builder(CACHE, counts[1], AtomicLong::get)
				.description("Cache-Zugriffe")
				.tags("cache", cache, "result", "miss")
				.register(registry);
		}

		for (String job : JOBS) {
			jobTimer(job);
		}

		for (String userId : topology.userIds()) {
			loginCounter(userId);
		}
	}

	@Scheduled(fixedDelayString = "${metric.generator.interval:1s}")
	public synchronized void tick() {
		tick++;
		for (int i = 0; i < props.requestsPerTick(); i++) {
			simulateRequest();
		}
		updateQueues();
		updatePools();
		simulateOrders();
		simulateLogins();
		simulateCache();
		simulateJobs();
		if (props.anomalies()) {
			anomalies.tick(rnd);
		}
	}

	private void simulateRequest() {
		String service = pick(topology.services());
		Topology.Endpoint endpoint = pick(topology.endpoints());
		Topology.Pod pod = pick(topology.pods(service));
		String status = status(service);

		double latency = topology.baseLatencyMs(service, endpoint) * Math.exp(rnd.nextGaussian() * 0.6);
		if (pod.equals(topology.slowPod())) {
			latency *= 4;
		}
		if (rnd.nextDouble() < 0.01) {
			latency *= 20; // Ausreißer
		}
		if (status.equals("503")) {
			latency = 5000 + rnd.nextDouble() * 25000; // Timeouts landen oberhalb des letzten Buckets
		}
		httpTimer(service, endpoint, status, pod).record(nanos(latency));

		payloadSummary(service, "request", pick(CONTENT_TYPES)).record(payloadBytes(endpoint.method()));
		payloadSummary(service, "response", pick(CONTENT_TYPES)).record(payloadBytes("GET"));

		List<String> tables = topology.tables(service);
		int queries = rnd.nextInt(4);
		for (int q = 0; q < queries; q++) {
			double dbMs = 0.5 + Math.exp(rnd.nextGaussian() * 1.2) * 2;
			dbTimer(service, pick(DB_OPERATIONS), pick(tables)).record(nanos(dbMs));
		}

		if (rnd.nextDouble() < 0.3 && topology.services().size() > 1) {
			String target;
			do {
				target = pick(topology.services());
			}
			while (target.equals(service));
			boolean failed = rnd.nextDouble() < (target.equals(topology.faultyService()) ? 0.2 : 0.02);
			double clientMs = 2 + Math.exp(rnd.nextGaussian()) * 15;
			clientTimer(service, target, failed ? "ERROR" : "SUCCESS").record(nanos(clientMs));
		}

		if (status.startsWith("5")) {
			Counter.builder(ERRORS)
				.description("Aufgetretene Exceptions")
				.tags("service", service, "exception", pick(EXCEPTIONS), "severity",
						status.equals("503") ? "critical" : "error")
				.register(registry)
				.increment();
		}
	}

	private String status(String service) {
		double r = rnd.nextDouble();
		if (service.equals(topology.faultyService())) {
			return r < 0.70 ? "200" : r < 0.75 ? "400" : r < 0.80 ? "404" : r < 0.92 ? "500" : "503";
		}
		return r < 0.90 ? "200" : r < 0.94 ? "400" : r < 0.98 ? "404" : r < 0.995 ? "500" : "503";
	}

	private double payloadBytes(String method) {
		double median = switch (method) {
			case "GET" -> 4096;
			case "POST", "PUT", "PATCH" -> 1500;
			default -> 200;
		};
		return Math.max(0, median * Math.exp(rnd.nextGaussian() * 1.5));
	}

	private void updateQueues() {
		for (String queue : QUEUES) {
			for (String priority : PRIORITIES) {
				for (String region : topology.regions()) {
					AtomicLong value = gaugeValues
						.get(key(QUEUE, Tags.of("queue", queue, "priority", priority, "region", region)));
					if (queue.equals("events") && region.equals(topology.backlogRegion())) {
						value.addAndGet(5 + rnd.nextInt(20)); // Rückstau wächst stetig
					}
					else {
						value.set(Math.clamp(value.get() + rnd.nextInt(21) - 10, 0, 10_000));
					}
				}
			}
		}
	}

	private void updatePools() {
		for (String service : topology.services()) {
			int active = service.equals(topology.faultyService()) ? POOL_SIZE : rnd.nextInt(POOL_SIZE / 2);
			int pending = active == POOL_SIZE ? 5 + rnd.nextInt(30) : 0;
			gaugeValues.get(key(POOL, Tags.of("service", service, "state", "active"))).set(active);
			gaugeValues.get(key(POOL, Tags.of("service", service, "state", "idle"))).set(POOL_SIZE - active);
			gaugeValues.get(key(POOL, Tags.of("service", service, "state", "pending"))).set(pending);
		}
	}

	private void simulateOrders() {
		int orders = 20 + rnd.nextInt(30);
		for (int i = 0; i < orders; i++) {
			double r = rnd.nextDouble();
			String status = r < 0.9 ? "completed" : r < 0.97 ? "cancelled" : "failed";
			orderCounter(pick(COUNTRIES), pick(PAYMENT_METHODS), pick(CHANNELS), status).increment();
		}
	}

	private void simulateLogins() {
		List<String> users = topology.userIds();
		if (users.isEmpty()) {
			return;
		}
		int logins = 1 + rnd.nextInt(Math.max(1, users.size() / 10));
		for (int i = 0; i < logins; i++) {
			loginCounter(pick(users)).increment();
		}
	}

	private void simulateCache() {
		for (String cache : CACHES) {
			double hitRate = switch (cache) {
				case "product" -> 0.95;
				case "price" -> 0.6;
				default -> 0.3;
			};
			AtomicLong[] counts = cacheCounts.get(cache);
			for (int i = 0; i < 100; i++) {
				counts[rnd.nextDouble() < hitRate ? 0 : 1].incrementAndGet();
			}
		}
	}

	private void simulateJobs() {
		Iterator<RunningJob> it = runningJobs.iterator();
		while (it.hasNext()) {
			RunningJob job = it.next();
			if (job.endTick() <= tick) {
				job.sample().stop();
				it.remove();
			}
		}
		if (rnd.nextDouble() < 0.2) {
			LongTaskTimer.Sample sample = jobTimer(pick(JOBS)).start();
			runningJobs.add(new RunningJob(sample, tick + 2 + rnd.nextInt(30)));
		}
	}

	private Timer httpTimer(String service, Topology.Endpoint endpoint, String status, Topology.Pod pod) {
		return Timer.builder(HTTP)
			.description("Simulierte HTTP-Requests, feste SLO-Buckets")
			.tags("service", service, "method", endpoint.method(), "uri", endpoint.uri(), "status", status,
					"status_class", status.charAt(0) + "xx", "region", pod.region(), "pod", pod.name())
			.serviceLevelObjectives(HTTP_SLO)
			.register(registry);
	}

	private Timer dbTimer(String service, String operation, String table) {
		return Timer.builder(DB)
			.description("Simulierte Datenbankabfragen, automatische Histogramm-Buckets")
			.tags("service", service, "operation", operation, "table", table)
			.publishPercentileHistogram()
			.minimumExpectedValue(Duration.ofMillis(1))
			.maximumExpectedValue(Duration.ofSeconds(10))
			.register(registry);
	}

	private DistributionSummary payloadSummary(String service, String direction, String contentType) {
		return DistributionSummary.builder(PAYLOAD)
			.description("Größe der Request- und Response-Bodies")
			.baseUnit("bytes")
			.tags("service", service, "direction", direction, "content_type", contentType)
			.serviceLevelObjectives(PAYLOAD_SLO)
			.register(registry);
	}

	private Timer clientTimer(String service, String target, String outcome) {
		return Timer.builder(CLIENT)
			.description("Aufrufe zwischen Services, clientseitige Quantile ohne Buckets")
			.tags("service", service, "target_service", target, "outcome", outcome)
			.publishPercentiles(CLIENT_PERCENTILES)
			.register(registry);
	}

	private Counter orderCounter(String country, String method, String channel, String status) {
		return Counter.builder(ORDERS)
			.description("Bestellungen")
			.tags("country", country, "currency", CURRENCY.get(country), "payment_method", method, "channel",
					channel, "status", status)
			.register(registry);
	}

	private LongTaskTimer jobTimer(String job) {
		return LongTaskTimer.builder(JOBS_ACTIVE)
			.description("Laufende Hintergrundjobs")
			.tags("job", job)
			.publishPercentileHistogram()
			.register(registry);
	}

	private Counter loginCounter(String userId) {
		return Counter.builder(LOGINS)
			.description("Logins je User, absichtlich hohe Kardinalität")
			.tags("user_id", userId, "region", topology.userRegion(userId))
			.register(registry);
	}

	private void gauge(String name, String description, Tags tags, long initial) {
		AtomicLong value = new AtomicLong(initial);
		gaugeValues.put(key(name, tags), value);
		Gauge.builder(name, value, AtomicLong::get).description(description).tags(tags).register(registry);
	}

	private static String key(String name, Tags tags) {
		return name + tags;
	}

	private <T> T pick(List<T> values) {
		return values.get(rnd.nextInt(values.size()));
	}

	private static Duration nanos(double millis) {
		return Duration.ofNanos((long) (millis * 1_000_000));
	}

}
