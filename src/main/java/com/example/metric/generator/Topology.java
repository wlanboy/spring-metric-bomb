package com.example.metric.generator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Feste, aus dem Seed abgeleitete Landschaft aus Services, Endpunkten, Regionen und Pods. Generator und
 * Katalog lesen beide hieraus, damit die erwarteten Serienzahlen zur Ausgabe passen.
 */
public final class Topology {

	public record Endpoint(String method, String uri) {
	}

	public record Pod(String region, String name) {
	}

	static final List<String> SERVICE_POOL = List.of("checkout", "catalog", "payment", "inventory", "shipping",
			"customer", "search", "recommendation", "notification", "auth");

	static final List<Endpoint> ENDPOINT_POOL = List.of(
			new Endpoint("GET", "/api/v1/items"),
			new Endpoint("GET", "/api/v1/items/{id}"),
			new Endpoint("POST", "/api/v1/items"),
			new Endpoint("PUT", "/api/v1/items/{id}"),
			new Endpoint("DELETE", "/api/v1/items/{id}"),
			new Endpoint("GET", "/api/v1/search"),
			new Endpoint("PATCH", "/api/v1/items/{id}"),
			new Endpoint("GET", "/api/v1/items/{id}/history"),
			new Endpoint("POST", "/api/v1/batch"),
			new Endpoint("GET", "/api/v1/export"));

	static final List<String> STATUSES = List.of("200", "400", "404", "500", "503");

	static final List<String> DB_OPERATIONS = List.of("select", "insert", "update", "delete");

	static final List<String> TABLE_POOL = List.of("orders", "order_items", "products", "prices", "payments",
			"refunds", "stock", "warehouses", "shipments", "customers", "addresses", "sessions", "search_index",
			"events");

	static final int TABLES_PER_SERVICE = 3;

	static final List<String> CONTENT_TYPES = List.of("application/json", "application/x-protobuf", "text/csv");

	static final List<String> DIRECTIONS = List.of("request", "response");

	static final List<String> QUEUES = List.of("orders", "emails", "events", "payments");

	static final List<String> PRIORITIES = List.of("high", "normal", "low");

	static final List<String> POOL_STATES = List.of("active", "idle", "pending");

	static final List<String> COUNTRIES = List.of("DE", "AT", "CH", "FR", "NL", "PL", "GB", "US");

	static final Map<String, String> CURRENCY = Map.of("DE", "EUR", "AT", "EUR", "CH", "CHF", "FR", "EUR", "NL",
			"EUR", "PL", "PLN", "GB", "GBP", "US", "USD");

	static final List<String> PAYMENT_METHODS = List.of("card", "paypal", "invoice", "sepa", "klarna");

	static final List<String> CHANNELS = List.of("web", "app", "api");

	static final List<String> ORDER_STATUSES = List.of("completed", "cancelled", "failed");

	static final List<String> CACHES = List.of("product", "price", "session");

	static final List<String> JOBS = List.of("import", "export", "reindex", "cleanup");

	static final List<String> OUTCOMES = List.of("SUCCESS", "ERROR");

	static final List<String> EXCEPTIONS = List.of("SocketTimeoutException", "SQLTransientConnectionException",
			"NullPointerException", "HttpServerErrorException", "IllegalStateException");

	private final List<String> services;

	private final List<Endpoint> endpoints;

	private final List<String> regions;

	private final Map<String, List<Pod>> podsByService = new HashMap<>();

	private final Map<String, Double> baseLatencyMs = new HashMap<>();

	private final Map<String, String> userRegion = new HashMap<>();

	private final List<String> userIds;

	public Topology(GeneratorProperties props) {
		Random rnd = new Random(props.seed());
		this.services = names(SERVICE_POOL, props.services(), "service-");
		this.endpoints = endpoints(props.endpointsPerService());
		this.regions = List.copyOf(props.regions());

		for (String service : services) {
			List<Pod> pods = new ArrayList<>();
			for (String region : regions) {
				for (int i = 0; i < props.podsPerRegion(); i++) {
					pods.add(new Pod(region, "%s-%s-%d".formatted(service, region, i)));
				}
			}
			podsByService.put(service, List.copyOf(pods));
			for (Endpoint endpoint : endpoints) {
				// Basislatenz zwischen 3 ms und ~400 ms, langsame Endpunkte seltener
				baseLatencyMs.put(key(service, endpoint), 3 + Math.pow(rnd.nextDouble(), 3) * 400);
			}
		}

		// Eindeutige IDs, sonst fallen doppelt gezogene zu einer Serie zusammen und die Serienzahl stimmt nicht
		Set<String> ids = new LinkedHashSet<>();
		while (ids.size() < props.users()) {
			String id = "u%06d".formatted(100000 + rnd.nextInt(GeneratorProperties.ID_SPACE));
			if (ids.add(id)) {
				userRegion.put(id, regions.get(rnd.nextInt(regions.size())));
			}
		}
		this.userIds = List.copyOf(ids);
	}

	private static List<String> names(List<String> pool, int count, String prefix) {
		List<String> result = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			result.add(i < pool.size() ? pool.get(i) : prefix + i);
		}
		return List.copyOf(result);
	}

	private static List<Endpoint> endpoints(int count) {
		List<Endpoint> result = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			result.add(i < ENDPOINT_POOL.size() ? ENDPOINT_POOL.get(i)
					: new Endpoint("GET", "/api/v1/resource" + i));
		}
		return List.copyOf(result);
	}

	private static String key(String service, Endpoint endpoint) {
		return service + ' ' + endpoint.method() + ' ' + endpoint.uri();
	}

	public List<String> services() {
		return services;
	}

	public List<Endpoint> endpoints() {
		return endpoints;
	}

	public List<String> regions() {
		return regions;
	}

	public List<Pod> pods(String service) {
		return podsByService.get(service);
	}

	public double baseLatencyMs(String service, Endpoint endpoint) {
		return baseLatencyMs.get(key(service, endpoint));
	}

	public List<String> tables(String service) {
		int offset = services.indexOf(service) * TABLES_PER_SERVICE;
		List<String> result = new ArrayList<>();
		for (int i = 0; i < TABLES_PER_SERVICE; i++) {
			result.add(TABLE_POOL.get((offset + i) % TABLE_POOL.size()));
		}
		return result;
	}

	public List<String> userIds() {
		return userIds;
	}

	public String userRegion(String userId) {
		return userRegion.get(userId);
	}

	/** Service mit stark erhöhter Fehlerquote (Szenario für den Analysator). */
	public String faultyService() {
		return services.get(Math.min(2, services.size() - 1));
	}

	/** Pod mit vierfacher Latenz (Szenario für den Analysator). */
	public Pod slowPod() {
		List<Pod> pods = pods(services.getFirst());
		return pods.getLast();
	}

	/** Region, in der die Queue {@code events} stetig wächst. */
	public String backlogRegion() {
		return regions.getLast();
	}

}
