# Gestion des étudiants — Ateliers 5, 6 et 7

[![CI](https://github.com/yawsf1/tp5-gestion-etudiants/actions/workflows/ci.yml/badge.svg)](https://github.com/yawsf1/tp5-gestion-etudiants/actions/workflows/ci.yml)

Application REST de gestion des étudiants (CRUD complet) conteneurisée avec un
`Dockerfile` multi-stage, orchestrée avec Docker Compose puis Kubernetes, protégée par
des tests JUnit, Cucumber et Selenium, et livrée automatiquement sur GHCR et dans un
Minikube éphémère par GitHub Actions.

## 1. Architecture

```
Navigateur / curl
      │  HTTP 127.0.0.1:8081
      ▼
┌──────────────────────────────┐        réseau interne        ┌────────────────────────┐
│ Conteneur web                │ ───────────────────────────► │ Conteneur db           │
│ Spring Boot 3.5 + Java 21    │   jdbc:postgresql://db:5432  │ PostgreSQL 16 (alpine) │
│ port interne 8080            │                              │ port interne 5432      │
└──────────────────────────────┘                              └───────────┬────────────┘
                                                                          │
                                                                  volume nommé
                                                                donnees_postgres
```

- Le port PostgreSQL n'est **pas publié** sur l'hôte : seule l'application Java y accède
  via le réseau Docker et le nom de service `db`.
- Le port `8081` est utilisé côté hôte car `8080` est déjà occupé par un autre projet
  local. Le port interne reste `8080` ; l'adaptation se fait uniquement dans
  `compose.yaml`.
- Les données sont stockées dans le volume nommé `donnees_postgres` : elles survivent à
  `docker compose down` et à la recréation des conteneurs.

## 2. Contenu du projet

| Fichier | Rôle |
| --- | --- |
| `src/main/java/.../model/Etudiant.java` | Entité JPA `etudiants` (`id`, `nom`, `email` unique) |
| `src/main/java/.../repository/EtudiantRepository.java` | Accès aux données Spring Data JPA |
| `src/main/java/.../controller/EtudiantController.java` | API REST CRUD `/api/etudiants` |
| `src/main/java/.../controller/ApiExceptionHandler.java` | Erreurs JSON : validation `400`, email déjà utilisé `409` |
| `src/main/resources/application.properties` | Configuration PostgreSQL via variables d'environnement |
| `src/main/resources/static/index.html` | Interface web pilotée par Selenium |
| `src/test/java/.../EtudiantControllerTest.java` | Tests d'intégration MockMvc sur H2 |
| `src/test/java/.../repository/EtudiantRepositoryTest.java` | Tests `@DataJpaTest` de la persistance |
| `src/test/java/.../cucumber/` | Configuration, étapes API et étapes Selenium |
| `src/test/resources/features/` | Scénarios Gherkin API, interface et smoke |
| `k8s/00-namespace.yaml` | Namespace `etudiants` |
| `k8s/10-db.yaml` | StatefulSet PostgreSQL, Service et PVC |
| `k8s/20-web.yaml` | ConfigMap, Deployment, probes et Service Spring Boot |
| `.github/workflows/ci.yml` | Pipeline CI/CD en quatre jobs |
| `Dockerfile` | Build multi-stage Maven → JRE, utilisateur non privilégié |
| `compose.yaml` | Services `db` + `web`, réseau, volume, health checks |
| `.env.example` | Modèle de variables d'environnement |
| `.dockerignore` | Contexte de build minimal |

## 3. API REST

| Méthode | URL | Description |
| --- | --- | --- |
| `GET` | `/api/etudiants` | Liste tous les étudiants |
| `GET` | `/api/etudiants/{id}` | Récupère un étudiant |
| `POST` | `/api/etudiants` | Crée un étudiant (`nom`, `email`) |
| `PUT` | `/api/etudiants/{id}` | Modifie un étudiant |
| `DELETE` | `/api/etudiants/{id}` | Supprime un étudiant |
| `GET` | `/actuator/health` | État de santé de l'application |

Exemples :

```bash
curl http://127.0.0.1:8081/api/etudiants
curl -X POST http://127.0.0.1:8081/api/etudiants \
  -H 'Content-Type: application/json' \
  -d '{"nom":"Amine Benali","email":"amine.benali@universite.ma"}'
curl -X PUT http://127.0.0.1:8081/api/etudiants/1 \
  -H 'Content-Type: application/json' \
  -d '{"nom":"Amine Benali","email":"amine.benali@univ.ma"}'
curl -X DELETE http://127.0.0.1:8081/api/etudiants/1
```

## 4. Dockerfile multi-stage

```dockerfile
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
...
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

Choix retenus au-delà du strict énoncé :

- `curl` est installé dans l'image finale pour que le `HEALTHCHECK` interroge réellement
  `/actuator/health` (le manuel signale que `java -version` ne prouve pas que l'API répond) ;
- l'utilisateur `10001` n'a aucun privilège root ;
- le JAR est copié depuis le stage de build : Maven et le JDK ne sont pas embarqués dans
  l'image finale ;
- `.dockerignore` exclut `target/`, `.git`, `.env`, les logs et les fichiers IDE afin de
  réduire le contexte de build et d'éviter de faire fuiter des secrets.

### Optimisation de la taille

Une première version basée sur `eclipse-temurin:21-jre-jammy` mesurait **512 Mo**. Le
passage à `eclipse-temurin:21-jre-alpine` (avec `apk add --no-cache curl`) réduit l'image
finale à **402 Mo**, soit environ **21 % de moins**, tout en conservant le healthcheck HTTP
et l'utilisateur non privilégié. Les couches Maven/JDK restent confinées au stage de build.

### Réponses aux questions

**1. Différence entre une image Docker et un conteneur ?**
Une image est un modèle immuable en lecture seule (système de fichiers + métadonnées +
commande de démarrage). Un conteneur est une instance en cours d'exécution de cette image,
avec sa couche inscriptible, son réseau et ses processus. On peut lancer plusieurs
conteneurs à partir d'une même image.

**2. Pourquoi le stage Maven n'est-il pas conservé dans l'image finale ?**
Le stage de build contient Maven, le JDK, le cache des dépendances et les sources, dont
l'application n'a pas besoin au runtime. Seul le JAR est copié dans l'image JRE finale :
l'image est plus petite, la surface d'attaque réduite et le démarrage plus rapide.

**3. Quel est l'intérêt de copier `pom.xml` avant `src/` ?**
Docker met en cache chaque couche. Tant que `pom.xml` ne change pas, la couche
`mvn dependency:go-offline` est réutilisée même si le code source change : les
dépendances ne sont pas retéléchargées à chaque build.

**4. Quel est l'impact de la suppression du répertoire `target` du contexte de build ?**
Le contexte envoyé au démon Docker est plus léger et un `target/` local obsolète ne peut
pas être copié par erreur dans l'image. Le build reste reproductible puisque le JAR est
reconstruit dans le stage Maven.

## 5. Variables d'environnement

Copier le modèle puis adapter les valeurs :

```bash
cp .env.example .env
```

```dotenv
POSTGRES_DB=universite
POSTGRES_USER=appuser
POSTGRES_PASSWORD=changez_moi
```

Le fichier local `.env` contient le mot de passe réel du TP ; il est ignoré par Git, comme
le rappelle `.gitignore`. Seul `.env.example` avec un mot de passe factice est versionné.

## 6. Démarrage

```bash
docker compose config          # valide et affiche la configuration résolue
docker compose up --build -d   # construit l'image et démarre db + web
docker compose ps              # état et santé des conteneurs
docker compose logs -f web     # journaux de l'application
docker compose exec db pg_isready -U appuser -d universite
```

Arrêt :

```bash
docker compose down            # arrête et supprime les conteneurs, conserve le volume
docker compose down -v         # supprime aussi le volume (perte des données)
```

## 7. Tests automatisés et CI (Atelier 6)

Les tests utilisent H2 en mémoire avec le profil `test` : aucun PostgreSQL ni Docker
n'est nécessaire, y compris dans GitHub Actions.

| Niveau | Fichier | Contenu |
| --- | --- | --- |
| Intégration JPA | `EtudiantRepositoryTest` | identifiant généré, unicité de l'email, suppression |
| Application | `GestionApplicationTests`, `EtudiantControllerTest` | démarrage Spring, cycle CRUD MockMvc, 404 |
| API (BDD) | `features/etudiants_api.feature` | ajout, doublon `409`, nom vide `400`, emails invalides |
| Interface (BDD) | `features/interface_web.feature` | parcours Selenium headless : ajout, doublon, nom vide |

```bash
# Tests rapides (JUnit)
mvn -B test -Dtest='!RunCucumberTest'

# Tests d'acceptation API + interface (Cucumber + Selenium)
mvn -B test -Dtest=RunCucumberTest

# Sous-ensembles par étiquette
mvn -B test -Dtest=RunCucumberTest -Dcucumber.filter.tags='@api'
mvn -B test -Dtest=RunCucumberTest -Dcucumber.filter.tags='@ui'
```

Résultat local : **6 tests JUnit** et **8 scénarios Cucumber** réussis. Le rapport HTML est
généré dans `target/cucumber-report/cucumber.html`.

Le workflow `.github/workflows/ci.yml` enchaîne deux jobs :

1. **Tests unitaires et d'intégration** : `mvn -B test -Dtest='!RunCucumberTest'` ;
2. **Tests d'acceptation (API et interface)** : `mvn -B test -Dtest=RunCucumberTest`, après
   succès du premier job. Le rapport Cucumber et les rapports Surefire sont publiés en
   artefacts, même en cas d'échec.

Les branches `main` et `develop` sont protégées : ces deux vérifications doivent être
vertes avant toute fusion, y compris pour un administrateur. Le pipeline a été validé par
le [run 48038806022](https://github.com/yawsf1/tp5-gestion-etudiants/actions/runs/48038806022)
(unit 30 s, acceptance 39 s). Une pull request volontairement rouge a été refusée par la
protection de branche ([run 48044425934](https://github.com/yawsf1/tp5-gestion-etudiants/actions/runs/48044425934)).
Le détail de l'atelier, les réponses aux questions et les preuves sont dans
[`docs/compte-rendu-tp6.md`](docs/compte-rendu-tp6.md).

## 8. Kubernetes et livraison (Atelier 7)

Les manifestes `k8s/` décrivent un namespace `etudiants`, PostgreSQL en `StatefulSet`
avec un PVC de 1 Gi, et l'application en `Deployment` à 2 répliques avec
`maxUnavailable: 0`. La `readinessProbe` inclut la base de données : un Pod dont la base
est injoignable est retiré du Service sans être redémarré.

```bash
docker build -t ghcr.io/yawsf1/tp5-gestion-etudiants:latest .
minikube image load ghcr.io/yawsf1/tp5-gestion-etudiants:latest
kubectl apply -f k8s/00-namespace.yaml
kubectl -n etudiants create secret generic db-credentials \
  --from-literal=POSTGRES_DB=universite \
  --from-literal=POSTGRES_USER=appuser \
  --from-literal=POSTGRES_PASSWORD='MotDePasse_TP_2026'
kubectl apply -f k8s/
kubectl -n etudiants port-forward svc/web 8090:8080
```

Le pipeline complète `unit` et `acceptance` avec :

- **Image Docker (GHCR)** : publiée sur `main` et sur les tags `v*`, avec les étiquettes
  `sha-<commit>`, `1.0.0`/`1.1.0` et `latest` (branche par défaut uniquement) ;
- **Déploiement Kubernetes (Minikube éphémère)** : déploie l'image `sha-<commit>`,
  attend le `rollout status`, puis exécute le smoke test Selenium
  `src/test/resources/features/smoke.feature` contre le Service déployé.

Les versions `v1.0.0` et `v1.1.0` ont été livrées par tag. Le détail des manifestes, de
l'exploitation (persistance, auto-réparation, mise à l'échelle, retour arrière, panne de
la base), des expériences d'échec et les réponses aux questions sont dans
[`docs/compte-rendu-tp7.md`](docs/compte-rendu-tp7.md).

## 9. Preuves d'exécution

Les traces sont conservées dans `preuves/` :

| Fichier | Contenu |
| --- | --- |
| `docker-compose-build.log` | Build de l'image et démarrage des services |
| `docker-compose-ps.txt` | État, santé, schéma et contenu de la base |
| `docker-images.txt` | Taille de l'image finale |
| `docker-history.txt` | Couches de l'image finale |
| `tests.txt` | Résultat de `mvn test` (2/2) |
| `api-crud.txt` | Scénario CRUD complet avec codes HTTP |
| `health.txt` | Réponse de `/actuator/health` |
| `persistance.txt` | Données conservées après `docker compose down` puis `up` |
| `logs.txt` | Journaux applicatifs et PostgreSQL |
| `tp6-tests-junit.txt` | 6 tests JUnit locaux réussis |
| `tp6-tests-cucumber.txt` | 8 scénarios Cucumber locaux réussis |
| `tp6-echec-volontaire-local.txt` | Échec Cucumber propagé par Surefire 3.6.1 |
| `tp6-rapport-cucumber.png` | Rapport HTML Cucumber avec un scénario Selenium |
| `tp6-interface.png` | Interface web avec le message de doublon |
| `tp6-ci-succes.txt` | Deux jobs verts, durées et artefacts |
| `tp6-ci-echec.txt` | Pipeline rouge et fusion refusée |
| `tp6-ci-main.txt` | Livraison sur `main` : deux jobs verts (run 48045423017) |
| `tp6-protection-branches.txt` | Vérifications exigées sur `main` et `develop` |

## 10. Nettoyage

```bash
docker compose down
docker image rm tp5-gestion-etudiants-web
```

## Auteur

Youssef Laayadi — TP DevOps.
