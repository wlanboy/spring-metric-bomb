package com.example.metric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.example.metric.generator.MetricCatalog;
import com.example.metric.generator.MetricGenerator;
import io.micrometer.core.instrument.MeterRegistry;

@SpringBootTest(properties = "metric.generator.interval=1h")
@AutoConfigureMetrics
@AutoConfigureMockMvc
class MetricApplicationTests {

	@Autowired
	MockMvc mvc;

	@Autowired
	MetricGenerator generator;

	@Autowired
	MetricCatalog catalog;

	@Autowired
	MeterRegistry registry;

	@BeforeEach
	void generate() {
		for (int i = 0; i < 5; i++) {
			generator.tick();
		}
	}

	@Test
	void prometheusExportContainsHistogramsSummariesAndAnomalies() throws Exception {
		String body = scrape();

		assertThat(body).contains("gen_http_server_requests_seconds_bucket{")
			.contains("le=\"0.005\"")
			.contains("le=\"+Inf\"")
			.contains("gen_db_query_duration_seconds_bucket{")
			.contains("gen_payload_size_bytes_bucket{")
			.contains("gen_client_request_duration_seconds{")
			.contains("quantile=\"0.99\"")
			.contains("gen_queue_depth{")
			.contains("gen_business_orders_total{")
			.contains("gen_user_logins_total{")
			.contains("gen_anomaly_unbounded_path_total{")
			.contains("gen_anomaly_wrong_buckets_seconds_bucket");
	}

	@Test
	void seriesCountsMatchCatalog() throws Exception {
		String body = scrape();
		for (MetricCatalog.MetricInfo info : catalog.describe(registry).metrics()) {
			if (info.dynamic()) {
				assertThat(info.currentSeries()).as(info.name()).isLessThanOrEqualTo(info.expectedSeries());
			}
			else {
				assertThat(info.currentSeries()).as(info.name()).isEqualTo(info.expectedSeries());
			}
		}
		// 4 Services x 6 Endpunkte x 5 Status x 6 Pods
		assertThat(labelSets(body, "gen_http_server_requests_seconds_count")).hasSize(720);
	}

	@Test
	void catalogEndpointDescribesMetrics() throws Exception {
		mvc.perform(get("/api/catalog"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.metrics[0].prometheusName").value("gen_http_server_requests_seconds"))
			.andExpect(jsonPath("$.metrics[0].buckets").value(12))
			.andExpect(jsonPath("$.scenarios[0].id").value("faulty-service"));
	}

	@Test
	void llmsTxtIsPlainTextUtf8() throws Exception {
		mvc.perform(get("/llms.txt"))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Type", "text/plain;charset=UTF-8"))
			.andExpect(content().string(startsWith("# spring-metric-bomb\n")))
			.andExpect(content().string(containsString("Präfix")));
	}

	@Test
	void timeoutsLieAboveLargestBucket() throws Exception {
		String body = scrape();
		Pattern bucket = Pattern.compile(
				"^gen_http_server_requests_seconds_bucket\\{[^}]*status=\"503\"[^}]*le=\"(10\\.0|\\+Inf)\"} (\\S+)$",
				Pattern.MULTILINE);
		double atTenSeconds = 0;
		double total = 0;
		for (MatchResult r : bucket.matcher(body).results().toList()) {
			if (r.group(1).equals("10.0")) {
				atTenSeconds += Double.parseDouble(r.group(2));
			}
			else {
				total += Double.parseDouble(r.group(2));
			}
		}
		assertThat(total).as("503-Antworten insgesamt").isPositive();
		assertThat(atTenSeconds).as("503-Antworten bis 10 s").isZero();
	}

	@Test
	void buildInfoCarriesVersion() throws Exception {
		assertThat(scrape()).containsPattern("gen_build_info\\{[^}]*version=\"[^\"]+\"");
	}

	private String scrape() throws Exception {
		return mvc.perform(get("/actuator/prometheus"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
	}

	private static Set<String> labelSets(String body, String metric) {
		Matcher m = Pattern.compile("^" + metric + "\\{([^}]*)}", Pattern.MULTILINE).matcher(body);
		return m.results().map(r -> r.group(1)).collect(Collectors.toSet());
	}

}
