package com.example.metric.generator;

import io.micrometer.core.instrument.MeterRegistry;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnBooleanProperty(name = "metric.generator.enabled", matchIfMissing = true)
class CatalogController {

	private final MetricCatalog catalog;

	private final MeterRegistry registry;

	CatalogController(MetricCatalog catalog, MeterRegistry registry) {
		this.catalog = catalog;
		this.registry = registry;
	}

	@GetMapping("/api/catalog")
	MetricCatalog.Catalog catalog() {
		return catalog.describe(registry);
	}

}
