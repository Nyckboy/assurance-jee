
# service-sinistres

Microservice de gestion des sinistres du projet **Sinistre-Pro**.

Le service permet de déclarer et consulter des sinistres, d'enregistrer des expertises et de suivre leur indemnisation.

Il communique avec `service-polices` via Spring Cloud OpenFeign et Eureka, et échange des événements avec les autres microservices via Apache Kafka.

**URL locale :** `http://localhost:8082`

## 1. Technologies utilisées

- Java 21
- Spring Boot 4
- Spring Data JPA
- Spring Cloud OpenFeign
- Netflix Eureka Client
- Spring Cloud Config Client
- Spring Kafka
- Apache Kafka
- H2 Database
- Maven
- JUnit 5
- Embedded Kafka

## 2. Fonctionnalités

### Gestion des sinistres

- Déclarer un nouveau sinistre.
- Consulter un sinistre par son identifiant.
- Consulter la liste des sinistres, ou ceux d'une police (`?policyId=`).
- Consulter un sinistre enrichi : expertises et police (lue via Feign).
- Corriger ou supprimer un sinistre encore `DECLARE`.
- Refuser un sinistre après son expertise.
- Vérifier la couverture d'une police via `service-polices`.
- Refuser les déclarations non couvertes.
- Publier l'événement Kafka `claim-declared`.

### Gestion des expertises

- Enregistrer une expertise pour un sinistre existant.
- Consulter les expertises associées à un sinistre.
- Vérifier que le sinistre possède le statut `DECLARE`.
- Passer le statut du sinistre à `EN_EXPERTISE`.
- Enregistrer le montant retenu après expertise.
- Publier l'événement Kafka `expertise-completed`.

### Gestion des indemnisations

- Consommer les événements Kafka `indemnity-paid`.
- Vérifier l'existence du sinistre.
- Vérifier la correspondance du `policyId`.
- Passer le statut du sinistre à `INDEMNISE`.
- Ignorer les événements dupliqués pour un sinistre déjà indemnisé.
- Conserver le montant retenu lors de l'expertise.

## 3. Statuts des sinistres

Les statuts disponibles sont :

| Statut | Description |
|--------|-------------|
| `EN_ATTENTE_POLICE` | Saga : police pas encore vérifiée |
| `EN_ATTENTE_PROVISION` | Saga : police valide, provision pas encore réservée |
| `DECLARE` | Sinistre déclaré |
| `EN_EXPERTISE` | Expertise enregistrée |
| `INDEMNISE` | Indemnisation effectuée |
| `REFUSE` | Sinistre refusé après son expertise |
| `ANNULE` | Sinistre annulé, ou rejeté par la saga |

Le traitement de l'expertise permet de passer de `DECLARE` à `EN_EXPERTISE`.

La réception d'un événement `indemnity-paid` valide permet de passer de `EN_EXPERTISE` à `INDEMNISE`.

`POST /api/claims/{id}/refuse` permet de passer de `EN_EXPERTISE` à `REFUSE`, avec un motif. `service-indemnites` refuse ensuite de calculer ou de payer une indemnité pour ce sinistre.

## 4. API REST

URL de base :

`http://localhost:8082`

| Méthode | Endpoint | Description |
|---------|----------|-------------|
| GET | `/api/claims` | Liste des sinistres (`?policyId=3` : ceux d'une police) |
| GET | `/api/claims/{id}` | Détails d'un sinistre |
| GET | `/api/claims/{id}/details` | Sinistre avec ses expertises et sa police |
| POST | `/api/claims` | Déclaration d'un sinistre (en-tête `Idempotency-Key` facultatif) |
| POST | `/api/claims/new` | Déclaration asynchrone (saga) : `202`, voir [`docs/SAGA.md`](../docs/SAGA.md) |
| POST | `/api/claims/{id}/cancel` | Annulation d'un sinistre non expertisé (`{"motif": "..."}`), libère sa provision |
| PUT | `/api/claims/{id}` | Correction d'un sinistre `DECLARE` (la police ne change pas) |
| DELETE | `/api/claims/{id}` | Suppression d'un sinistre `DECLARE` |
| POST | `/api/claims/{id}/refuse` | Refus d'un sinistre `EN_EXPERTISE` (`{"motif": "..."}`) |
| POST | `/api/claims/{claimId}/expertises` | Création d'une expertise |
| GET | `/api/claims/{claimId}/expertises` | Liste des expertises d'un sinistre |

Les requêtes utilisent des DTO validés avec `@Valid` (`ClaimRequest`, `ExpertiseRequest`) et les réponses des DTO (`ClaimResponse`, `ExpertiseResponse`) : les entités JPA ne sont jamais exposées. L'identifiant, le statut et le montant retenu sont fixés par le service, jamais par l'appelant.

**Idempotence :** renvoyer la même déclaration avec le même `Idempotency-Key` renvoie `200` et le sinistre déjà créé, sans nouvel événement Kafka. La même clé avec un autre contenu renvoie `422`.

⚠️ `service-indemnites` (`GET /api/claims/{id}`) et `service-polices` (`GET /api/claims?policyId=`) lisent `ClaimResponse` via Feign : ne pas renommer ses champs.

**Erreurs** (centralisées dans `ApiExceptionHandler`, `@RestControllerAdvice`), toujours au format `{"timestamp","status","error","message"}` :

| Statut | Cas |
|--------|-----|
| 400 | Champ invalide (`@Valid`, tous les champs fautifs sont listés), JSON illisible, police inexistante |
| 404 | Sinistre inexistant |
| 409 | Action impossible dans le statut actuel (expertise, correction ou suppression hors `DECLARE`, refus hors `EN_EXPERTISE`) |
| 422 | Sinistre non couvert par la police (avec la raison), ou `Idempotency-Key` réutilisée avec un autre contenu |
| 503 | `service-polices` injoignable |

### 4.1. Déclarer un sinistre

**Requête :**

```http
POST /api/claims
Content-Type: application/json
```

**Corps JSON :**

```json
{
  "policyId": 1,
  "souscripteurEmail": "test@example.com",
  "dateSinistre": "2026-11-01",
  "type": "COLLISION",
  "montantDeclare": 15000
}
```

Le service contacte `service-polices` pour vérifier que la garantie couvre le sinistre.

Si la couverture est valide, le sinistre est enregistré avec le statut `DECLARE`.

**Exemple de réponse :**

```json
{
  "id": 1,
  "policyId": 1,
  "souscripteurEmail": "test@example.com",
  "dateSinistre": "2026-11-01",
  "type": "COLLISION",
  "montantDeclare": 15000,
  "montantRetenu": null,
  "statut": "DECLARE"
}
```

### 4.2. Consulter un sinistre

```http
GET /api/claims/1
```

### 4.3. Consulter tous les sinistres

```http
GET /api/claims
```

### 4.4. Créer une expertise

**Requête :**

```http
POST /api/claims/1/expertises
Content-Type: application/json
```

**Corps JSON :**

```json
{
  "expertNom": "Expert Test",
  "date": "2026-11-22",
  "montantEstime": 12000,
  "avis": "FAVORABLE"
}
```

Lors de la création :

1. Le service vérifie l'existence du sinistre.
2. Le sinistre doit être au statut `DECLARE`.
3. L'expertise est enregistrée.
4. Le statut du sinistre devient `EN_EXPERTISE`.
5. Le champ `montantRetenu` reçoit le montant estimé.
6. L'événement Kafka `expertise-completed` est publié après validation de la transaction.

**Exemple de réponse :**

```json
{
  "id": 1,
  "claimId": 1,
  "expertNom": "Expert Test",
  "date": "2026-11-22",
  "montantEstime": 12000,
  "avis": "FAVORABLE"
}
```

### 4.5. Consulter les expertises

```http
GET /api/claims/1/expertises
```

## 5. Intégration avec service-polices

Le microservice utilise Spring Cloud OpenFeign pour communiquer avec `service-polices`.

Le service distant est découvert grâce à Eureka, sous le nom `service-polices`.

### Vérification de couverture

Endpoint appelé sur le microservice des polices :

```http
GET /api/policies/{policyId}/coverage?claimType={type}
```

**Exemple de réponse :**

```json
{
  "policyId": 1,
  "claimType": "COLLISION",
  "covered": true,
  "reason": "Covered",
  "plafond": 30000.00,
  "franchise": 1000.00
}
```

Un sinistre ne peut être déclaré que si `covered` vaut `true`.

Le microservice ne consulte jamais directement la base de données de `service-polices`.

### Résilience

`PolicyClient` est protégé par Retry, Circuit Breaker et timeouts, configurés pour tous les services dans [`config-repo/application.properties`](../config-repo/application.properties). Si `service-polices` reste indisponible, une déclaration renvoie `503` ; la vue enrichie est renvoyée sans la police, avec un avertissement.

## 6. Architecture événementielle Kafka

Le service utilise Apache Kafka pour communiquer avec les autres microservices.

| Topic | Rôle de service-sinistres | Description |
|-------|--------------------------|-------------|
| `claim-declared` | Producteur | Déclaration d'un sinistre |
| `expertise-completed` | Producteur | Expertise terminée |
| `indemnity-paid` | Consommateur | Indemnisation effectuée |

### 6.1. Événement claim-declared

**Topic :** `claim-declared`

**Producteur :** `service-sinistres`

**Clé Kafka :** `claimId` converti en chaîne de caractères.

**Déclenchement :** après validation de la transaction enregistrant un sinistre couvert.

**Contrat JSON :**

```json
{
  "claimId": 12,
  "policyId": 3,
  "souscripteurEmail": "assure@example.com",
  "dateSinistre": "2026-11-01",
  "type": "COLLISION",
  "montantDeclare": 4200.00
}
```

L'événement contient exactement six champs.

`dateSinistre` utilise le format ISO-8601 `yyyy-MM-dd`.

`montantDeclare` est un nombre JSON.

Le producteur utilise `JacksonJsonSerializer` et désactive les en-têtes de type JSON.

La publication intervient via `@TransactionalEventListener` avec la phase `AFTER_COMMIT`.

Aucun événement n'est publié si la déclaration est refusée avant validation de la transaction.

### 6.2. Événement expertise-completed

**Topic :** `expertise-completed`

**Producteur :** `service-sinistres`

**Clé Kafka :** `claimId` converti en chaîne de caractères.

**Contrat JSON :**

```json
{
  "claimId": 12
}
```

Cet événement contient uniquement l'identifiant du sinistre.

Il est déclenché après l'enregistrement réussi d'une expertise et la validation de la transaction.

**Classe événement :**

`ma.sinistrepro.claims.event.ExpertiseCompletedEvent`

**Classe producteur :**

`ma.sinistrepro.claims.event.ExpertiseEventProducer`

La publication Kafka se fait après le commit de la transaction grâce à `@TransactionalEventListener(AFTER_COMMIT)`.

### 6.3. Événement indemnity-paid

**Topic :** `indemnity-paid`

**Producteur :** `service-indemnites`

**Consommateur :** `service-sinistres`

**Clé Kafka :** `claimId` converti en chaîne de caractères.

**Contrat JSON :**

```json
{
  "indemnityId": 10,
  "claimId": 12,
  "policyId": 3,
  "montantCalcule": 12000.00,
  "dateVirement": "2026-11-22"
}
```

Le consommateur utilise les classes :

- `IndemnityPaidEvent`
- `IndemnityPaidEventConsumer`

Le consommateur est déclaré avec :

```java
@KafkaListener(
    topics = "indemnity-paid",
    groupId = "${spring.application.name}"
)
```

À la réception de l'événement :

1. Le message JSON est désérialisé.
2. Les champs obligatoires sont validés.
3. Le sinistre correspondant au `claimId` est recherché.
4. Le `policyId` est comparé avec celui du sinistre.
5. Si le sinistre est déjà `INDEMNISE`, aucun changement n'est effectué.
6. Sinon, son statut doit être `EN_EXPERTISE`.
7. Le statut passe à `INDEMNISE` dans une transaction.

Le champ `montantRetenu` est conservé.

Le montant payé reste géré par `service-indemnites`.

### 6.4. Fiabilité des événements

Les producteurs `claim-declared` et `expertise-completed` publient leurs messages après le commit des transactions locales.

Cette approche évite de publier les événements associés à des transactions annulées, mais ne garantit pas une livraison exactement une fois entre la base de données et Kafka.

En cas de panne entre le commit et la publication, un événement peut être perdu.

Une architecture de production nécessiterait notamment :

- Un mécanisme Transactional Outbox pour les producteurs.
- Une stratégie de retry.
- Une Dead Letter Topic pour les messages non traitables.
- Un suivi des erreurs de publication.
- Une gestion durable des événements dupliqués.

Le service `service-indemnites` utilise une table Outbox pour enregistrer ses événements `indemnity-paid`.

Le consommateur de `service-sinistres` gère les répétitions simples d'événements lorsqu'un sinistre possède déjà le statut `INDEMNISE`.

Un message `indemnity-paid` qui ne pourra jamais être appliqué (JSON illisible, champs manquants, sinistre inconnu, autre police, statut incorrect) est journalisé puis ignoré, au lieu d'être réessayé 10 fois par Kafka.

## 7. Configuration

La configuration est servie par le Config Server (voir [`docs/CONFIG_SERVER.md`](../docs/CONFIG_SERVER.md)) :

| Fichier | Contenu |
|---------|---------|
| [`config-repo/service-sinistres.properties`](../config-repo/service-sinistres.properties) | Base H2, JPA, console H2, adresse Kafka, `max.block.ms=5000` |
| `config-repo/application.properties` | Partagé : adresse Eureka (`EUREKA_URL`), nommage des instances, endpoints actuator |
| `src/main/resources/application.properties` | Nom, port, import du Config Server et sérialiseurs Kafka (liés au code) |
| `src/test/resources/config/application.properties` | Tests : Config Server et Eureka désactivés |

Avec `max.block.ms=5000`, si Kafka est arrêté, déclarer un sinistre ou enregistrer une expertise attend au plus 5 s (60 s par défaut).

### Configuration locale

| Composant | Adresse |
|-----------|---------|
| service-sinistres | `http://localhost:8082` |
| service-polices | `http://localhost:8081` |
| Eureka Server | `http://localhost:8761` |
| Kafka | `localhost:9092` |
| Config Server (optionnel) | `http://localhost:8888` |

### Variables d'environnement

| Variable | Description |
|----------|-------------|
| `KAFKA_BOOTSTRAP_SERVERS` | Adresse du broker Kafka |
| `EUREKA_URL` | Adresse d'enregistrement Eureka (config partagée) |
| `CONFIG_SERVER_URL` | Adresse du Config Server |

`service-polices` est découvert par son nom de service via Eureka.

### Base de données

Le service utilise H2 en mémoire (`jdbc:h2:mem:claimsdb`, défini dans `config-repo/service-sinistres.properties`).

Les données ne sont pas conservées après l'arrêt du processus.

La console H2 est configurée sur :

`http://localhost:8082/h2-console`

## 8. Tests automatisés

Les tests sont écrits avec JUnit 5, Spring Boot Test et Embedded Kafka.

Ils permettent de tester les événements sans dépendre d'un broker Kafka Docker externe.

### Tests disponibles

| Classe | Vérifications |
|--------|---------------|
| `ServiceSinistresApplicationTests` | Chargement du contexte Spring |
| `ClaimDeclaredKafkaIntegrationTest` | Publication d'un sinistre couvert et absence de publication en cas de refus |
| `ExpertiseCompletedKafkaIntegrationTest` | Publication de l'expertise, validation du contrat JSON et absence d'événement en cas de rejet |
| `IndemnityPaidKafkaIntegrationTest` | Réception Kafka, passage à `INDEMNISE`, idempotence, vérification du `policyId` et messages invalides ignorés |
| `ClaimLifecycleApiTests` | Idempotence (dont requêtes simultanées), correction, suppression, refus, vue enrichie |
| `PolicyClientResilienceTests` | Retry, Circuit Breaker et timeout sur le client Feign réel |
| `ClaimApiTests` | API REST (MockMvc) : contrat JSON lu par `service-indemnites`, validation `@Valid`, statuts d'erreur 400/404/409/422/503 |

### Exécuter tous les tests

Depuis le dossier `service-sinistres` :

```bash
bash ./mvnw clean test
```

### Exécuter uniquement les tests Kafka expertise

```bash
bash ./mvnw -Dtest=ExpertiseCompletedKafkaIntegrationTest test
```

### Exécuter uniquement les tests Kafka indemnisation

```bash
bash
./mvnw -Dtest=IndemnityPaidKafkaIntegrationTest test
```

### Résultats

Les tests ont été exécutés localement le 22 novembre 2026.

**Résultat : BUILD SUCCESS**

Les tests d'intégration utilisent un broker Kafka embarqué et ne nécessitent pas de démarrer `service-polices`.

## 9. Démarrage local

### Prérequis

- JDK 21 ou compatible
- Maven Wrapper
- Docker pour le broker Kafka local
- Eureka Server
- service-polices

### Démarrer Kafka

Si le conteneur `sinistre-kafka` existe déjà :

```bash
docker start sinistre-kafka
```

### Démarrer Eureka

Depuis la racine du dépôt :

```bash
cd discovery-server
bash ./mvnw spring-boot:run
```

### Démarrer service-polices

Dans un terminal séparé :

```bash
cd service-polices
bash ./mvnw spring-boot:run
```

### Démarrer service-sinistres

Dans un troisième terminal :

```bash
cd service-sinistres
bash ./mvnw spring-boot:run
```

Chaque application doit rester en cours d'exécution dans son terminal.

### Vérifier les services

Ouvrir le tableau de bord Eureka :

`http://localhost:8761`

Vérifier la présence de :

- `DISCOVERY-SERVER`
- `SERVICE-POLICES`
- `SERVICE-SINISTRES`

## 10. Vérification Kafka manuelle

Pour consulter les messages du topic `expertise-completed` :

```bash
docker exec sinistre-kafka \
  /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic expertise-completed \
  --from-beginning \
  --property print.key=true \
  --property key.separator=" : "
```

Exemple de message reçu :

```text
1 : {"claimId":1}
```

Ce résultat a été validé lors des tests manuels du 22 novembre 2026.

## 11. Limites actuelles

- La base H2 est utilisée uniquement pour le développement et les tests.
- Les données sont perdues lors du redémarrage du service.
- La publication Kafka après commit ne fournit pas de garantie de livraison durable.
- Les mécanismes de retry et de Dead Letter Topic doivent être définis pour la production.
- Les tests d'intégration complets entre tous les microservices restent à valider par l'équipe.

## 12. Dépôt GitHub

**Dépôt :**

https://github.com/Nyckboy/assurance-jee

**Branche de développement :**

`feature/claims-management`

Les modifications de `service-sinistres` sont développées et testées sur cette branche avant leur intégration dans `main`.
