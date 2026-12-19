package com.example.metric.generator;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

class GeneratorPropertiesTests {

	static GeneratorProperties props(Duration interval, int services, int endpoints, List<String> regions,
			int pods, int requests, int users, int maxPaths) {
		return new GeneratorProperties(true, interval, 42, services, endpoints, regions, pods, requests, users, true,
				maxPaths);
	}

	static GeneratorProperties defaults() {
		return props(Duration.ofSeconds(1), 4, 6, List.of("eu-central-1", "eu-west-1", "us-east-1"), 2, 500, 250,
				2000);
	}

	@Test
	void acceptsDefaultsAndLowerBounds() {
		assertThatNoException().isThrownBy(GeneratorPropertiesTests::defaults);
		assertThatNoException()
			.isThrownBy(() -> props(Duration.ofMillis(1), 1, 1, List.of("r"), 1, 0, 0, 0));
		assertThatNoException().isThrownBy(() -> props(Duration.ofSeconds(1), 1, 1, List.of("r"), 1, 0,
				GeneratorProperties.ID_SPACE, GeneratorProperties.ID_SPACE));
	}

	@Test
	void rejectsInvalidValues() {
		Duration s = Duration.ofSeconds(1);
		List<String> r = List.of("r");
		assertThatIllegalArgumentException().isThrownBy(() -> props(Duration.ZERO, 1, 1, r, 1, 0, 0, 0))
			.withMessageContaining("interval");
		assertThatIllegalArgumentException().isThrownBy(() -> props(null, 1, 1, r, 1, 0, 0, 0))
			.withMessageContaining("interval");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 0, 1, r, 1, 0, 0, 0))
			.withMessageContaining("services");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 0, r, 1, 0, 0, 0))
			.withMessageContaining("endpoints-per-service");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, List.of(), 1, 0, 0, 0))
			.withMessageContaining("regions");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, null, 1, 0, 0, 0))
			.withMessageContaining("regions");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, List.of("a", " "), 1, 0, 0, 0))
			.withMessageContaining("regions");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, List.of("a", "a"), 1, 0, 0, 0))
			.withMessageContaining("Duplikate");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, r, 0, 0, 0, 0))
			.withMessageContaining("pods-per-region");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, r, 1, -1, 0, 0))
			.withMessageContaining("requests-per-tick");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> props(s, 1, 1, r, 1, 0, GeneratorProperties.ID_SPACE + 1, 0))
			.withMessageContaining("users");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, r, 1, 0, -1, 0))
			.withMessageContaining("users");
		assertThatIllegalArgumentException().isThrownBy(() -> props(s, 1, 1, r, 1, 0, 0, -1))
			.withMessageContaining("max-unbounded-paths");
	}

}
