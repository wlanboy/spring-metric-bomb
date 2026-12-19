package com.example.metric.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class TopologyTests {

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 250, 5000, 50_000 })
	void userIdsAreUniqueAndAllHaveARegion(int users) {
		GeneratorProperties props = GeneratorPropertiesTests.props(Duration.ofSeconds(1), 4, 6,
				List.of("eu-central-1", "us-east-1"), 2, 0, users, 0);
		Topology topology = new Topology(props);

		assertThat(topology.userIds()).hasSize(users).doesNotHaveDuplicates();
		assertThat(topology.userIds()).allSatisfy(id -> assertThat(topology.userRegion(id)).isNotNull());
	}

	@Test
	void sameSeedGivesSameTopology() {
		GeneratorProperties props = GeneratorPropertiesTests.defaults();
		assertThat(new Topology(props).userIds()).isEqualTo(new Topology(props).userIds());
	}

	@Test
	void loginSeriesMatchCatalogForManyUsers() {
		GeneratorProperties props = GeneratorPropertiesTests.props(Duration.ofSeconds(1), 2, 2, List.of("r"), 1, 10,
				5000, 0);
		MeterRegistry registry = new SimpleMeterRegistry();
		Topology topology = new Topology(props);
		new MetricGenerator(registry, topology, props, new AnomalyGenerator(registry, topology, props), "test");

		assertThat(registry.find(MetricGenerator.LOGINS).meters()).hasSize(5000);
	}

	@Test
	void smallestTopologyRuns() {
		GeneratorProperties props = GeneratorPropertiesTests.props(Duration.ofSeconds(1), 1, 1, List.of("r"), 1, 50,
				0, 5);
		MeterRegistry registry = new SimpleMeterRegistry();
		Topology topology = new Topology(props);
		MetricGenerator generator = new MetricGenerator(registry, topology, props,
				new AnomalyGenerator(registry, topology, props), "test");

		for (int i = 0; i < 10; i++) {
			generator.tick();
		}
		MetricCatalog.Catalog catalog = new MetricCatalog(topology, props).describe(registry);
		assertThat(catalog.metrics()).allSatisfy(info -> assertThat(info.currentSeries()).as(info.name())
			.isLessThanOrEqualTo(info.expectedSeries()));
	}

}
