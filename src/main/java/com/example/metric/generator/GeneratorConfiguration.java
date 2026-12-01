package com.example.metric.generator;

import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(GeneratorProperties.class)
@ConditionalOnBooleanProperty(name = "metric.generator.enabled", matchIfMissing = true)
class GeneratorConfiguration {

	@Bean
	Topology topology(GeneratorProperties props) {
		return new Topology(props);
	}

	@Bean
	AnomalyGenerator anomalyGenerator(MeterRegistry registry, Topology topology, GeneratorProperties props) {
		return new AnomalyGenerator(registry, topology, props);
	}

	@Bean
	MetricGenerator metricGenerator(MeterRegistry registry, Topology topology, GeneratorProperties props,
			AnomalyGenerator anomalies) {
		return new MetricGenerator(registry, topology, props, anomalies);
	}

	@Bean
	MetricCatalog metricCatalog(Topology topology, GeneratorProperties props) {
		return new MetricCatalog(topology, props);
	}

}
