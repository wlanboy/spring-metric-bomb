package com.example.metric.generator;

import static com.example.metric.generator.Topology.CACHES;
import static com.example.metric.generator.Topology.CHANNELS;
import static com.example.metric.generator.Topology.CONTENT_TYPES;
import static com.example.metric.generator.Topology.COUNTRIES;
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

import java.util.ArrayList;
import java.util.List;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.distribution.HistogramSupport;

/**
 * Beschreibt, was der Generator erzeugt: Metriken mit Typ, Labels, erwarteter Serienzahl und den Befunden,
 * die ein Analysator finden soll, dazu die eingebauten Szenarien. Dient als Sollwert für Tests des
 * Analysators.
 */
public class MetricCatalog {

	/**
	 * @param name          Name in Micrometer-Schreibweise
	 * @param prometheusName Basisname im Prometheus-Export (ohne {@code _bucket}, {@code _count} usw.)
	 * @param type          Prometheus-Typ
	 * @param labels        Label-Namen, ohne {@code le} und {@code quantile}
	 * @param expectedSeries Anzahl Label-Kombinationen, bei dynamischen Metriken die Obergrenze
	 * @param dynamic       Serien entstehen erst zur Laufzeit
	 * @param currentSeries aktuell registrierte Label-Kombinationen
	 * @param buckets       Bucket-Grenzen je Serie inklusive {@code +Inf}, 0 ohne Histogramm
	 * @param findings      Befunde, die ein Analysator melden sollte
	 */
	public record MetricInfo(String name, String prometheusName, String type, List<String> labels,
			int expectedSeries, boolean dynamic, int currentSeries, int buckets, List<String> findings) {
	}

	public record Scenario(String id, String description, String signal) {
	}

	public record Catalog(GeneratorProperties settings, int totalExpectedSeries, List<MetricInfo> metrics,
			List<Scenario> scenarios) {
	}

	private final Topology topology;

	private final GeneratorProperties props;

	public MetricCatalog(Topology topology, GeneratorProperties props) {
		this.topology = topology;
		this.props = props;
	}

	public Catalog describe(MeterRegistry registry) {
		int services = topology.services().size();
		int endpoints = topology.endpoints().size();
		int regions = topology.regions().size();
		int pods = regions * props.podsPerRegion();
		int users = topology.userIds().size();

		List<MetricInfo> metrics = new ArrayList<>();
		Builder b = new Builder(registry, metrics);

		b.add(MetricGenerator.HTTP, "gen_http_server_requests_seconds", "histogram",
				List.of("service", "method", "uri", "status", "status_class", "region", "pod"),
				services * endpoints * STATUSES.size() * pods, false,
				List.of("Label status_class ist aus status ableitbar (redundant)",
						"Label pod erzeugt Churn bei jedem Deployment",
						"Höchste Serienzahl im Export, Kardinalität = Produkt aller Labelwerte",
						"Timeouts (503) liegen oberhalb des größten Buckets von 10 s"));
		b.add(MetricGenerator.DB, "gen_db_query_duration_seconds", "histogram",
				List.of("service", "operation", "table"), services * DB_OPERATIONS.size() * TABLES_PER_SERVICE,
				false, List.of("Automatische Percentile-Buckets: sehr viele Buckets je Serie, viele davon leer"));
		b.add(MetricGenerator.PAYLOAD, "gen_payload_size_bytes", "histogram",
				List.of("service", "direction", "content_type"), services * DIRECTIONS.size() * CONTENT_TYPES.size(),
				false, List.of("Exponentielle Buckets in Bytes, sauber benannt"));
		b.add(MetricGenerator.CLIENT, "gen_client_request_duration_seconds", "summary",
				List.of("service", "target_service", "outcome"), services * (services - 1) * OUTCOMES.size(), false,
				List.of("Clientseitige Quantile lassen sich nicht über Pods oder Services aggregieren"));
		b.add(MetricGenerator.QUEUE, "gen_queue_depth", "gauge", List.of("queue", "priority", "region"),
				QUEUES.size() * PRIORITIES.size() * regions, false,
				List.of("queue=events in region=" + topology.backlogRegion() + " wächst monoton"));
		b.add(MetricGenerator.POOL, "gen_pool_connections", "gauge", List.of("service", "state"),
				services * POOL_STATES.size(), false,
				List.of("Pool von service=" + topology.faultyService() + " ist dauerhaft ausgeschöpft"));
		b.add(MetricGenerator.ORDERS, "gen_business_orders_total", "counter",
				List.of("country", "currency", "payment_method", "channel", "status"),
				COUNTRIES.size() * PAYMENT_METHODS.size() * CHANNELS.size() * ORDER_STATUSES.size(), false,
				List.of("Label currency ist aus country ableitbar (redundant)"));
		b.add(MetricGenerator.ERRORS, "gen_errors_total", "counter", List.of("service", "exception", "severity"),
				services * EXCEPTIONS.size() * 2, true, List.of("Serien entstehen erst beim ersten Fehler"));
		b.add(MetricGenerator.CACHE, "gen_cache_requests_total", "counter", List.of("cache", "result"),
				CACHES.size() * 2, false, List.of("cache=session hat eine Trefferquote von etwa 30 %"));
		b.add(MetricGenerator.JOBS_ACTIVE, "gen_jobs_active_seconds", "histogram", List.of("job"),
				JOBS.size(), false,
				List.of("Long-Task-Timer als Gauge-Histogramm: _gcount und _gsum statt _count und _sum"));
		b.add(MetricGenerator.LOGINS, "gen_user_logins_total", "counter", List.of("user_id", "region"), users,
				false, List.of("Label user_id: hohe Kardinalität, wächst mit der Nutzerzahl"));
		b.add(MetricGenerator.BUILD_INFO, "gen_build_info", "gauge", List.of("version", "java_version", "seed"),
				1, false, List.of("Info-Metrik, Wert immer 1 (gewolltes Muster)"));

		if (props.anomalies()) {
			b.add(AnomalyGenerator.UNBOUNDED_PATH, "gen_anomaly_unbounded_path_total", "counter", List.of("path"),
					props.maxUnboundedPaths(), true,
					List.of("Label path enthält IDs statt Template, Serienzahl wächst bis zur Obergrenze"));
			b.add(AnomalyGenerator.WRONG_BUCKETS, "gen_anomaly_wrong_buckets_seconds", "histogram", List.of(), 1,
					true, List.of("Buckets in Minuten, Werte in Millisekunden: alles im ersten Bucket"));
			b.add(AnomalyGenerator.CONSTANT, "gen_anomaly_constant", "gauge", List.of(), 1, false,
					List.of("Wert ändert sich nie"));
			b.add(AnomalyGenerator.NEVER_INCREMENTED, "gen_anomaly_never_incremented_total", "counter",
					List.of("service"), services, false, List.of("Counter bleibt dauerhaft 0"));
			b.add(AnomalyGenerator.MIXED_CASE, "gen_anomaly_mixed_case_total", "counter", List.of("method"),
					AnomalyGenerator.MIXED_METHODS.size(), true,
					List.of("Labelwerte unterscheiden sich nur in der Groß-/Kleinschreibung"));
			b.add(AnomalyGenerator.COUNTER_AS_GAUGE, "gen_anomaly_counter_as_gauge", "gauge", List.of(), 1, false,
					List.of("Steigt monoton, sollte ein Counter mit _total sein"));
			b.add(AnomalyGenerator.UNIT_MISMATCH, "gen_anomaly_latency", "gauge", List.of(), 1, false,
					List.of("Latenz in Millisekunden ohne Einheit im Namen, Prometheus erwartet Sekunden"));
			b.add(AnomalyGenerator.EMPTY_LABEL, "gen_anomaly_empty_label_total", "counter",
					List.of("service", "tenant"), services * 4, true,
					List.of("Label tenant ist meistens leer, Prometheus behandelt leere Labels wie fehlende"));
		}

		List<Scenario> scenarios = List.of(
				new Scenario("faulty-service",
						"service=" + topology.faultyService() + " liefert etwa 25 % 5xx",
						"gen_http_server_requests_seconds_count nach status_class, gen_errors_total, "
								+ "gen_client_request_duration_seconds_count{outcome=\"ERROR\"}, gen_pool_connections"),
				new Scenario("slow-pod", "pod=" + topology.slowPod().name() + " antwortet viermal langsamer",
						"histogram_quantile über gen_http_server_requests_seconds_bucket nach pod"),
				new Scenario("queue-backlog",
						"queue=events in region=" + topology.backlogRegion() + " wird nicht abgearbeitet",
						"deriv(gen_queue_depth[5m]) > 0"),
				new Scenario("timeouts",
						"503-Antworten dauern 10,5 bis 30 s und liegen damit oberhalb des größten Buckets von 10 s",
						"Bei status=\"503\" ist le=\"+Inf\" gefüllt, le=\"10.0\" bleibt 0"),
				new Scenario("low-cache-hit-rate", "cache=session trifft nur in etwa 30 % der Fälle",
						"rate(gen_cache_requests_total{result=\"hit\"}) / rate(gen_cache_requests_total)"));

		int total = metrics.stream().mapToInt(MetricInfo::expectedSeries).sum();
		return new Catalog(props, total, metrics, scenarios);
	}

	private record Builder(MeterRegistry registry, List<MetricInfo> metrics) {

		void add(String name, String prometheusName, String type, List<String> labels, int expectedSeries,
				boolean dynamic, List<String> findings) {
			var meters = registry.find(name).meters();
			int buckets = meters.stream().findFirst().map(Builder::buckets).orElse(0);
			metrics.add(new MetricInfo(name, prometheusName, type, labels, expectedSeries, dynamic, meters.size(),
					buckets, findings));
		}

		private static int buckets(Meter meter) {
			if (meter instanceof HistogramSupport histogram) {
				int counts = histogram.takeSnapshot().histogramCounts().length;
				return counts == 0 ? 0 : counts + 1; // le="+Inf" kommt im Export dazu
			}
			return 0;
		}

	}

}
