package com.example.metric.generator;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Steuert Umfang und Takt des Metrik-Generators.
 *
 * @param enabled            Generator an- oder abschalten
 * @param interval           Abstand zwischen zwei Simulationsschritten
 * @param seed               Startwert des Zufallsgenerators, gleicher Seed ergibt gleiche Topologie
 * @param services           Anzahl simulierter Services
 * @param endpointsPerService Anzahl Endpunkte je Service
 * @param regions            Regionen, je Region laufen {@code podsPerRegion} Pods pro Service
 * @param podsPerRegion      Pods je Service und Region
 * @param requestsPerTick    simulierte HTTP-Requests pro Schritt
 * @param users              Anzahl User-IDs für die Metrik mit hoher Kardinalität
 * @param anomalies          absichtlich fehlerhafte Metriken erzeugen
 * @param maxUnboundedPaths  Obergrenze für die ungebremst wachsende Pfad-Metrik
 */
@ConfigurationProperties("metric.generator")
public record GeneratorProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("1s") Duration interval,
		@DefaultValue("42") long seed,
		@DefaultValue("4") int services,
		@DefaultValue("6") int endpointsPerService,
		@DefaultValue({ "eu-central-1", "eu-west-1", "us-east-1" }) List<String> regions,
		@DefaultValue("2") int podsPerRegion,
		@DefaultValue("500") int requestsPerTick,
		@DefaultValue("250") int users,
		@DefaultValue("true") boolean anomalies,
		@DefaultValue("2000") int maxUnboundedPaths) {

	/** Anzahl unterschiedlicher sechsstelliger IDs, aus denen User-IDs und Pfad-IDs gezogen werden. */
	static final int ID_SPACE = 900_000;

	public GeneratorProperties {
		require(interval != null && interval.isPositive(), "interval muss größer als 0 sein, ist " + interval);
		require(services >= 1, "services muss mindestens 1 sein, ist " + services);
		require(endpointsPerService >= 1, "endpoints-per-service muss mindestens 1 sein, ist " + endpointsPerService);
		require(regions != null && !regions.isEmpty(), "regions darf nicht leer sein");
		require(regions.stream().noneMatch(r -> r == null || r.isBlank()), "regions enthält einen leeren Eintrag");
		require(regions.stream().distinct().count() == regions.size(), "regions enthält Duplikate: " + regions);
		require(podsPerRegion >= 1, "pods-per-region muss mindestens 1 sein, ist " + podsPerRegion);
		require(requestsPerTick >= 0, "requests-per-tick darf nicht negativ sein, ist " + requestsPerTick);
		require(users >= 0 && users <= ID_SPACE, "users muss zwischen 0 und " + ID_SPACE + " liegen, ist " + users);
		require(maxUnboundedPaths >= 0 && maxUnboundedPaths <= ID_SPACE,
				"max-unbounded-paths muss zwischen 0 und " + ID_SPACE + " liegen, ist " + maxUnboundedPaths);
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalArgumentException("metric.generator: " + message);
		}
	}

}
