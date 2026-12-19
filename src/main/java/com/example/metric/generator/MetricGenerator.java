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
import static com.example.metric.generator.Topology.TABLES_PER_SERVICE;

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
import io.micrometer.core.instrument.Timer;

/**
 * Erzeugt eine große Menge realistisch aussehender Metriken: Timer mit festen und automatischen Buckets,
 * Summaries mit Quantilen, Gauges, Function-Counter, Long-Task-Timer und Counter mit vielen Labels.
 * Fehlerhafte Metriken für den Analysator kommen aus {@link AnomalyGenerator}.
 * <p>
 * Alle Meter mit fester Kardinalität werden einmal im Konstruktor registriert und in Arrays abgelegt. Ein
 * Simulationsschritt greift nur noch per Index darauf zu, statt bei jedem Request den Meter über
 * {@code builder().register()} in der Registry nachzuschlagen.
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

	/** Timeouts liegen sicher oberhalb des größten HTTP-Buckets von 10 s. */
	static final double TIMEOUT_MIN_MS = 10_500;

	static final double TIMEOUT_MAX_MS = 30_000;

	static final double[] PAYLOAD_SLO = { 256, 1024, 4096, 16384, 65536, 262144, 1048576, 4194304 };

	static final double[] CLIENT_PERCENTILES = { 0.5, 0.9, 0.95, 0.99 };

	static final int POOL_SIZE = 20;

	// Indizes in STATUSES, POOL_STATES und OUTCOMES
	private static final int STATUS_503 = STATUSES.indexOf("503");

	private static final int POOL_ACTIVE = POOL_STATES.indexOf("active");

	private static final int POOL_IDLE = POOL_STATES.indexOf("idle");

	private static final int POOL_PENDING = POOL_STATES.indexOf("pending");

	private static final int OUTCOME_SUCCESS = OUTCOMES.indexOf("SUCCESS");

	private static final int OUTCOME_ERROR = OUTCOMES.indexOf("ERROR");

	private static final List<String> SEVERITIES = List.of("critical", "error");

	private final MeterRegistry registry;

	private final Topology topology;

	private final GeneratorProperties props;

	private final AnomalyGenerator anomalies;

	private final String version;

	private final Random rnd;

	private final List<String> services;

	private final int faultyService;

	private final int backlogRegion;

	// [service][endpoint][status][pod]
	private final Timer[][][][] http;

	// [service][table][operation]
	private final Timer[][][] db;

	// [service][direction][contentType]
	private final DistributionSummary[][][] payload;

	// [service][target][outcome], null für service == target
	private final Timer[][][] client;

	// [service][exception][severity], entsteht erst beim ersten Fehler
	private final Counter[][][] errors;

	// [queue][priority][region]
	private final AtomicLong[][][] queueDepth;

	// [service][state]
	private final AtomicLong[][] pool;

	// [country][paymentMethod][channel][status]
	private final Counter[][][][] orders;

	// [user]
	private final Counter[] logins;

	private final LongTaskTimer[] jobs;

	private final Map<String, AtomicLong[]> cacheCounts = new HashMap<>();

	private final List<RunningJob> runningJobs = new ArrayList<>();

	private long tick;

	private record RunningJob(LongTaskTimer.Sample sample, long endTick) {
	}

	public MetricGenerator(MeterRegistry registry, Topology topology, GeneratorProperties props,
			AnomalyGenerator anomalies, String version) {
		this.registry = registry;
		this.topology = topology;
		this.props = props;
		this.anomalies = anomalies;
		this.version = version;
		this.rnd = new Random(props.seed());
		this.services = topology.services();
		this.faultyService = services.indexOf(topology.faultyService());
		this.backlogRegion = topology.regions().indexOf(topology.backlogRegion());

		int s = services.size();
		this.http = new Timer[s][topology.endpoints().size()][STATUSES.size()][];
		this.db = new Timer[s][TABLES_PER_SERVICE][DB_OPERATIONS.size()];
		this.payload = new DistributionSummary[s][DIRECTIONS.size()][CONTENT_TYPES.size()];
		this.client = new Timer[s][s][OUTCOMES.size()];
		this.errors = new Counter[s][EXCEPTIONS.size()][SEVERITIES.size()];
		this.pool = new AtomicLong[s][POOL_STATES.size()];
		this.queueDepth = new AtomicLong[QUEUES.size()][PRIORITIES.size()][topology.regions().size()];
		this.orders = new Counter[COUNTRIES.size()][PAYMENT_METHODS.size()][CHANNELS.size()][ORDER_STATUSES.size()];
		this.logins = new Counter[topology.userIds().size()];
		this.jobs = new LongTaskTimer[JOBS.size()];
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
			.tags("version", version, "java_version", Runtime.version().toString(), "seed",
					Long.toString(props.seed()))
			.register(registry);

		for (int s = 0; s < services.size(); s++) {
			String service = services.get(s);
			List<Topology.Pod> pods = topology.pods(service);
			for (int e = 0; e < topology.endpoints().size(); e++) {
				for (int st = 0; st < STATUSES.size(); st++) {
					http[s][e][st] = new Timer[pods.size()];
					for (int p = 0; p < pods.size(); p++) {
						http[s][e][st][p] = httpTimer(service, topology.endpoints().get(e), STATUSES.get(st),
								pods.get(p));
					}
				}
			}
			List<String> tables = topology.tables(service);
			for (int t = 0; t < tables.size(); t++) {
				for (int op = 0; op < DB_OPERATIONS.size(); op++) {
					db[s][t][op] = dbTimer(service, DB_OPERATIONS.get(op), tables.get(t));
				}
			}
			for (int d = 0; d < DIRECTIONS.size(); d++) {
				for (int c = 0; c < CONTENT_TYPES.size(); c++) {
					payload[s][d][c] = payloadSummary(service, DIRECTIONS.get(d), CONTENT_TYPES.get(c));
				}
			}
			for (int t = 0; t < services.size(); t++) {
				if (t != s) {
					for (int o = 0; o < OUTCOMES.size(); o++) {
						client[s][t][o] = clientTimer(service, services.get(t), OUTCOMES.get(o));
					}
				}
			}
			for (int st = 0; st < POOL_STATES.size(); st++) {
				pool[s][st] = gauge(POOL, "Verbindungen im Connection-Pool", st == POOL_IDLE ? POOL_SIZE : 0,
						"service", service, "state", POOL_STATES.get(st));
			}
		}

		for (int q = 0; q < QUEUES.size(); q++) {
			for (int p = 0; p < PRIORITIES.size(); p++) {
				for (int r = 0; r < topology.regions().size(); r++) {
					queueDepth[q][p][r] = gauge(QUEUE, "Nachrichten in der Queue", rnd.nextInt(50), "queue",
							QUEUES.get(q), "priority", PRIORITIES.get(p), "region", topology.regions().get(r));
				}
			}
		}

		for (int c = 0; c < COUNTRIES.size(); c++) {
			for (int m = 0; m < PAYMENT_METHODS.size(); m++) {
				for (int ch = 0; ch < CHANNELS.size(); ch++) {
					for (int st = 0; st < ORDER_STATUSES.size(); st++) {
						orders[c][m][ch][st] = orderCounter(COUNTRIES.get(c), PAYMENT_METHODS.get(m),
								CHANNELS.get(ch), ORDER_STATUSES.get(st));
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

		for (int j = 0; j < JOBS.size(); j++) {
			jobs[j] = jobTimer(JOBS.get(j));
		}

		List<String> userIds = topology.userIds();
		for (int u = 0; u < userIds.size(); u++) {
			logins[u] = loginCounter(userIds.get(u));
		}
	}

	/** Ein Simulationsschritt. Der Takt kommt aus {@link GeneratorConfiguration}. */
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
		int s = rnd.nextInt(services.size());
		String service = services.get(s);
		int e = rnd.nextInt(topology.endpoints().size());
		Topology.Endpoint endpoint = topology.endpoints().get(e);
		List<Topology.Pod> pods = topology.pods(service);
		int p = rnd.nextInt(pods.size());
		int status = status(s);

		double latency = topology.baseLatencyMs(service, endpoint) * Math.exp(rnd.nextGaussian() * 0.6);
		if (pods.get(p).equals(topology.slowPod())) {
			latency *= 4;
		}
		if (rnd.nextDouble() < 0.01) {
			latency *= 20; // Ausreißer
		}
		if (status == STATUS_503) {
			// Timeouts landen oberhalb des letzten Buckets
			latency = TIMEOUT_MIN_MS + rnd.nextDouble() * (TIMEOUT_MAX_MS - TIMEOUT_MIN_MS);
		}
		http[s][e][status][p].record(nanos(latency));

		payload[s][0][rnd.nextInt(CONTENT_TYPES.size())].record(payloadBytes(endpoint.method()));
		payload[s][1][rnd.nextInt(CONTENT_TYPES.size())].record(payloadBytes("GET"));

		int queries = rnd.nextInt(4);
		for (int q = 0; q < queries; q++) {
			double dbMs = 0.5 + Math.exp(rnd.nextGaussian() * 1.2) * 2;
			int op = rnd.nextInt(DB_OPERATIONS.size());
			int table = rnd.nextInt(TABLES_PER_SERVICE);
			db[s][table][op].record(nanos(dbMs));
		}

		if (rnd.nextDouble() < 0.3 && services.size() > 1) {
			int target;
			do {
				target = rnd.nextInt(services.size());
			}
			while (target == s);
			boolean failed = rnd.nextDouble() < (target == faultyService ? 0.2 : 0.02);
			double clientMs = 2 + Math.exp(rnd.nextGaussian()) * 15;
			client[s][target][failed ? OUTCOME_ERROR : OUTCOME_SUCCESS].record(nanos(clientMs));
		}

		if (STATUSES.get(status).startsWith("5")) {
			error(s, rnd.nextInt(EXCEPTIONS.size()), status == STATUS_503 ? 0 : 1).increment();
		}
	}

	/** Index in {@link Topology#STATUSES}: 200, 400, 404, 500, 503. */
	private int status(int service) {
		double r = rnd.nextDouble();
		if (service == faultyService) {
			return r < 0.70 ? 0 : r < 0.75 ? 1 : r < 0.80 ? 2 : r < 0.92 ? 3 : 4;
		}
		return r < 0.90 ? 0 : r < 0.94 ? 1 : r < 0.98 ? 2 : r < 0.995 ? 3 : 4;
	}

	private Counter error(int service, int exception, int severity) {
		Counter counter = errors[service][exception][severity];
		if (counter == null) {
			counter = Counter.builder(ERRORS)
				.description("Aufgetretene Exceptions")
				.tags("service", services.get(service), "exception", EXCEPTIONS.get(exception), "severity",
						SEVERITIES.get(severity))
				.register(registry);
			errors[service][exception][severity] = counter;
		}
		return counter;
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
		int events = QUEUES.indexOf("events");
		for (int q = 0; q < QUEUES.size(); q++) {
			for (AtomicLong[] byRegion : queueDepth[q]) {
				for (int r = 0; r < byRegion.length; r++) {
					AtomicLong value = byRegion[r];
					if (q == events && r == backlogRegion) {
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
		for (int s = 0; s < services.size(); s++) {
			int active = s == faultyService ? POOL_SIZE : rnd.nextInt(POOL_SIZE / 2);
			int pending = active == POOL_SIZE ? 5 + rnd.nextInt(30) : 0;
			pool[s][POOL_ACTIVE].set(active);
			pool[s][POOL_IDLE].set(POOL_SIZE - active);
			pool[s][POOL_PENDING].set(pending);
		}
	}

	private void simulateOrders() {
		int count = 20 + rnd.nextInt(30);
		for (int i = 0; i < count; i++) {
			double r = rnd.nextDouble();
			int status = r < 0.9 ? 0 : r < 0.97 ? 1 : 2; // completed, cancelled, failed
			orders[rnd.nextInt(COUNTRIES.size())][rnd.nextInt(PAYMENT_METHODS.size())][rnd
				.nextInt(CHANNELS.size())][status].increment();
		}
	}

	private void simulateLogins() {
		if (logins.length == 0) {
			return;
		}
		int count = 1 + rnd.nextInt(Math.max(1, logins.length / 10));
		for (int i = 0; i < count; i++) {
			logins[rnd.nextInt(logins.length)].increment();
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
			LongTaskTimer.Sample sample = jobs[rnd.nextInt(jobs.length)].start();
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

	private AtomicLong gauge(String name, String description, long initial, String... tags) {
		AtomicLong value = new AtomicLong(initial);
		Gauge.builder(name, value, AtomicLong::get).description(description).tags(tags).register(registry);
		return value;
	}

	private static Duration nanos(double millis) {
		return Duration.ofNanos((long) (millis * 1_000_000));
	}

}
