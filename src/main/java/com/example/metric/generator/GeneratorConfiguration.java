package com.example.metric.generator;

import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(GeneratorProperties.class)
@ConditionalOnBooleanProperty(name = "metric.generator.enabled", matchIfMissing = true)
class GeneratorConfiguration {

	/** Ohne {@code META-INF/build-info.properties}, etwa beim Start aus der IDE ohne Maven-Build. */
	static final String UNKNOWN_VERSION = "unknown";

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
			AnomalyGenerator anomalies, ObjectProvider<BuildProperties> buildProperties) {
		BuildProperties build = buildProperties.getIfAvailable();
		String version = (build != null && build.getVersion() != null) ? build.getVersion() : UNKNOWN_VERSION;
		return new MetricGenerator(registry, topology, props, anomalies, version);
	}

	@Bean
	MetricCatalog metricCatalog(Topology topology, GeneratorProperties props) {
		return new MetricCatalog(topology, props);
	}

	/** Takt direkt aus {@link GeneratorProperties#interval()}, damit der Standardwert nur an einer Stelle steht. */
	@Bean
	SchedulingConfigurer generatorSchedule(MetricGenerator generator, GeneratorProperties props) {
		return registrar -> registrar.addFixedDelayTask(generator::tick, props.interval());
	}

}
