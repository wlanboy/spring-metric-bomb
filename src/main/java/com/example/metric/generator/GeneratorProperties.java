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
}
