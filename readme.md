# metric

Spring-Boot-Anwendung, die per Micrometer eine große Menge simulierter Metriken erzeugt und im
Prometheus-Format ausliefert. Ein Teil der Metriken ist absichtlich fehlerhaft. Die Anwendung ist eine
Testdatenquelle für einen Metrik-Analysator. Neben den Metriken liefert sie unter `/api/catalog` die
Befunde, die der Analysator darin finden sollte.

## Voraussetzungen

- Java 25
- Maven über den mitgelieferten Wrapper (`./mvnw`)

Das Projekt nutzt Spring Boot 4.2 mit Actuator, Spring MVC und `micrometer-registry-prometheus`.

## Bauen und starten

```bash
./mvnw package
java -jar target/metric-0.0.1-SNAPSHOT.jar
```

Oder direkt aus dem Quellcode:

```bash
./mvnw spring-boot:run
```

Die Anwendung lauscht auf Port 8080. Ein anderer Port geht mit `--server.port=18080`.

Die Tests laufen mit `./mvnw test`.

## Endpunkte

| Pfad                             | Inhalt                                                     |
|----------------------------------|------------------------------------------------------------|
| `/actuator/prometheus`           | alle Metriken im Prometheus-Textformat                     |
| `/api/catalog`                   | Katalog der erzeugten Metriken, Szenarien und Sollbefunde  |
| `/actuator/metrics`              | Metriken über die Actuator-API                             |
| `/actuator/health`               | Health-Check                                               |
| `/livez`, `/readyz`              | Liveness- und Readiness-Probe für Kubernetes               |
| `/actuator/info`                 | Info-Endpunkt                                              |
| `/llms.txt`                      | Projektbeschreibung für LLMs nach llmstxt.org              |

```bash
curl -s localhost:8080/actuator/prometheus | grep '^gen_'
curl -s localhost:8080/api/catalog | jq '.totalExpectedSeries'
```

## Was erzeugt wird

Der Generator simuliert einen kleinen Onlineshop. Dazu gehören Services mit HTTP-Endpunkten, verteilt auf
Regionen und Pods, sowie Datenbankabfragen, Aufrufe zwischen Services, Queues, Connection-Pools, Caches, Hintergrundjobs,
Bestellungen und Logins. Alle Metriken beginnen mit `gen_`.

Services, Endpunkte, Pods und User-IDs leitet die Klasse `Topology` aus dem Seed ab. Gleicher Seed ergibt
dieselbe Landschaft und dieselbe Wertefolge. Mit den Standardwerten entstehen 3554 Label-Kombinationen.
Der Prometheus-Export hat direkt nach dem Start rund 15.500 Zeilen (2,5 MB). Sobald die Pfad-Metrik ihre
Obergrenze erreicht hat, sind es rund 17.500 Zeilen (2,7 MB).

### Reguläre Metriken

| Prometheus-Name                        | Typ       | Besonderheit                                                  |
|----------------------------------------|-----------|---------------------------------------------------------------|
| `gen_http_server_requests_seconds`     | histogram | feste SLO-Buckets von 5 ms bis 10 s, höchste Serienzahl       |
| `gen_db_query_duration_seconds`        | histogram | automatische Percentile-Buckets                               |
| `gen_payload_size_bytes`               | histogram | exponentielle Buckets in Bytes                                |
| `gen_client_request_duration_seconds`  | summary   | clientseitige Quantile 0.5, 0.9, 0.95, 0.99                   |
| `gen_queue_depth`                      | gauge     | Nachrichten je Queue, Priorität und Region                    |
| `gen_pool_connections`                 | gauge     | Verbindungen je Service und Zustand                           |
| `gen_business_orders_total`            | counter   | Bestellungen mit fünf Labels                                  |
| `gen_errors_total`                     | counter   | Serien entstehen erst beim ersten Fehler                      |
| `gen_cache_requests_total`             | counter   | Function-Counter für Treffer und Fehlschläge                  |
| `gen_jobs_active_seconds`              | histogram | Long-Task-Timer                                               |
| `gen_user_logins_total`                | counter   | Label `user_id` mit hoher Kardinalität                        |
| `gen_build_info`                       | gauge     | Info-Metrik, Wert immer 1                                     |

### Absichtlich fehlerhafte Metriken

Diese Metriken entstehen nur mit `metric.generator.anomalies=true`, dem Standardwert.

| Prometheus-Name                        | Fehler                                                          |
|----------------------------------------|-----------------------------------------------------------------|
| `gen_anomaly_unbounded_path_total`     | Label `path` enthält IDs statt Template, wächst bis zur Obergrenze |
| `gen_anomaly_wrong_buckets_seconds`    | Buckets in Minuten, Werte in Millisekunden                      |
| `gen_anomaly_constant`                 | Wert ändert sich nie                                            |
| `gen_anomaly_never_incremented_total`  | Counter bleibt dauerhaft 0                                      |
| `gen_anomaly_mixed_case_total`         | Labelwerte unterscheiden sich nur in der Schreibweise           |
| `gen_anomaly_counter_as_gauge`         | steigt monoton, ist aber eine Gauge                             |
| `gen_anomaly_latency`                  | Millisekunden ohne Einheit im Namen                             |
| `gen_anomaly_empty_label_total`        | Label `tenant` ist meistens leer                                |

Auch die regulären Metriken enthalten Befunde, etwa das redundante Label `status_class` oder die aus
`country` ableitbare `currency`. Die vollständige Liste je Metrik steht im Feld `findings` des Katalogs.

### Szenarien

In die Daten sind Störungen eingebaut, die ein Analysator erkennen sollte. Mit den Standardwerten betreffen
sie folgende Services, Pods und Regionen:

| ID                    | Störung                                                    | Erkennbar an                                              |
|-----------------------|------------------------------------------------------------|-----------------------------------------------------------|
| `faulty-service`      | `payment` liefert etwa 25 % 5xx, Pool ausgeschöpft         | `status_class`, `gen_errors_total`, `gen_pool_connections` |
| `slow-pod`            | `checkout-us-east-1-1` antwortet viermal langsamer         | `histogram_quantile` nach `pod`                           |
| `queue-backlog`       | Queue `events` in `us-east-1` wird nicht abgearbeitet      | `deriv(gen_queue_depth[5m]) > 0`                          |
| `timeouts`            | 503-Antworten dauern 10,5 bis 30 s                         | bei `status="503"` Treffer in `le="+Inf"`, `le="10.0"` bleibt 0 |
| `low-cache-hit-rate`  | Cache `session` trifft nur in etwa 30 % der Fälle          | Verhältnis von `result="hit"` zu allen Zugriffen          |

Bei anderen Einstellungen zeigt `/api/catalog` die tatsächlich betroffenen Namen.

## Konfiguration

Alle Werte stehen unter dem Präfix `metric.generator` in `application.properties` und lassen sich wie
üblich per Kommandozeile oder Umgebungsvariable überschreiben, etwa `METRIC_GENERATOR_SERVICES=8`.

| Property                  | Standard                             | Bedeutung                                          |
|---------------------------|--------------------------------------|----------------------------------------------------|
| `enabled`                 | `true`                               | Generator und `/api/catalog` an- oder abschalten   |
| `interval`                | `1s`                                 | Abstand zwischen zwei Simulationsschritten         |
| `seed`                    | `42`                                 | Startwert des Zufallsgenerators                    |
| `services`                | `4`                                  | Anzahl Services (bis 10 mit Namen, danach `service-N`) |
| `endpoints-per-service`   | `6`                                  | Endpunkte je Service                               |
| `regions`                 | `eu-central-1,eu-west-1,us-east-1`   | Regionen                                           |
| `pods-per-region`         | `2`                                  | Pods je Service und Region                         |
| `requests-per-tick`       | `500`                                | simulierte HTTP-Requests pro Schritt               |
| `users`                   | `250`                                | User-IDs für `gen_user_logins_total`               |
| `anomalies`               | `true`                               | fehlerhafte Metriken erzeugen                      |
| `max-unbounded-paths`     | `2000`                               | Obergrenze für `gen_anomaly_unbounded_path_total`  |

Ungültige Werte, etwa `services=0`, eine leere Regionsliste oder mehr als 900.000 `users`, brechen den Start
mit einer Fehlermeldung ab.

Die Serienzahl wächst mit dem Produkt der Werte. Allein die HTTP-Metrik hat
`services × endpoints-per-service × 5 Status × regions × pods-per-region` Serien, jede davon mit 12 Buckets.

## Aufbau

| Klasse                    | Aufgabe                                                            |
|---------------------------|--------------------------------------------------------------------|
| `GeneratorProperties`     | Konfiguration                                                      |
| `GeneratorConfiguration`  | legt die Beans an und startet den Simulationsschritt im Takt von `interval` |
| `Topology`                | Services, Endpunkte, Pods und User aus dem Seed, Ziele der Szenarien |
| `MetricGenerator`         | registriert die regulären Metriken und simuliert jeden Schritt     |
| `AnomalyGenerator`        | fehlerhafte Metriken                                               |
| `MetricCatalog`           | Sollwerte: Typ, Labels, erwartete und aktuelle Serien, Befunde     |
| `CatalogController`       | liefert den Katalog unter `/api/catalog`                           |
| `LlmsTxtController`       | liefert `src/main/resources/static/llms.txt` unter `/llms.txt` mit `charset=UTF-8` aus |

## Lizenz

Apache License 2.0, siehe [LICENSE](LICENSE).
