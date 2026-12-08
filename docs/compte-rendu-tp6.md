# Atelier 6 — Tests automatisés avec JUnit, Cucumber, Selenium et GitHub Actions

## 1. Objectif

L'application `gestion-etudiants` de l'Atelier 5 fonctionnait, mais aucun test ne
protégeait son comportement. Cet atelier met en place les trois niveaux de la pyramide
des tests, puis les exécute automatiquement dans GitHub Actions :

- **intégration légère** : JUnit 5 + `@DataJpaTest` sur la couche d'accès aux données ;
- **acceptation API** : Cucumber + client HTTP du JDK, sans dépendance supplémentaire ;
- **acceptation interface** : Cucumber + Selenium WebDriver en mode headless.

Le pipeline sépare les tests rapides des tests lents et empêche la fusion d'une pull
request dont les vérifications échouent.

## 2. Pyramide des tests retenue

| Niveau | Outil | Ce qui est vérifié | Rapidité | Nombre |
| --- | --- | --- | --- | --- |
| Intégration légère | JUnit 5 + `@DataJpaTest` | Persistance, identifiant généré, unicité de l'email, suppression | Très rapide | 3 tests |
| Acceptation API | Cucumber + `HttpClient` | Règles métier de l'API et codes HTTP | Rapide | 5 scénarios |
| Acceptation interface | Cucumber + Selenium | Parcours réel dans Chrome headless | Lent | 3 scénarios |

Les tests JUnit et Cucumber utilisent H2 en mémoire avec le profil `test` : aucun
PostgreSQL ni Docker n'est nécessaire, y compris dans le runner GitHub.

## 3. Préparation du projet

### 3.1. Versions Maven

`pom.xml` ajoute les propriétés demandées et importe le BOM Cucumber :

```xml
<properties>
  <java.version>21</java.version>
  <cucumber.version>7.33.0</cucumber.version>
  <junit-jupiter.version>5.14.1</junit-jupiter.version>
</properties>

<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>io.cucumber</groupId>
      <artifactId>cucumber-bom</artifactId>
      <version>${cucumber.version}</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>
```

Les dépendances de test ajoutées sont `cucumber-java`, `cucumber-spring`,
`cucumber-junit-platform-engine`, `junit-platform-suite`, `selenium-java` et H2.
`spring-boot-starter-validation` est ajouté côté application pour que les contraintes
`@NotBlank` et `@Email` soient réellement vérifiées par le contrôleur.

> **Correctif de compatibilité :** avec le Surefire 3.5.3 hérité de Spring Boot 3.5.3,
> les scénarios Cucumber s'exécutaient mais les échecs étaient ignorés
> (`Tests run: 0`, `BUILD SUCCESS`). Le plugin est donc explicitement fixé à
> **Surefire 3.6.1**, qui remonte correctement les scénarios et leurs échecs
> (`Tests run: 8`, `BUILD FAILURE` en cas de scénario rouge). Ce point a été vérifié
> localement avant l'exécution du pipeline.

### 3.2. Profil de test

`src/test/resources/application-test.properties` remplace la configuration PostgreSQL :

```properties
spring.datasource.url=jdbc:h2:mem:testdb;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1
spring.datasource.driver-class-name=org.h2.Driver
spring.datasource.username=sa
spring.datasource.password=
spring.jpa.hibernate.ddl-auto=create-drop
management.endpoints.web.exposure.include=health
```

Toutes les classes de test portent `@ActiveProfiles("test")`, y compris la configuration
Cucumber Spring.

### 3.3. Validation et erreurs métier

L'entité porte les contraintes suivantes :

```java
@NotBlank(message = "Le nom est obligatoire")
private String nom;

@NotBlank(message = "L'email est obligatoire")
@Email(message = "L'email est invalide")
@Column(nullable = false, unique = true, length = 150)
private String email;
```

Le contrôleur active la validation avec `@Valid` sur `POST` et `PUT`.
`ApiExceptionHandler` traduit les erreurs en JSON :

| Situation | Statut | Corps |
| --- | --- | --- |
| Champ invalide (`MethodArgumentNotValidException`) | `400` | `{"message":"Le nom est obligatoire"}` ou `{"message":"L'email est invalide"}` |
| Email déjà utilisé (`DataIntegrityViolationException`) | `409` | `{"message":"Cet email est déjà utilisé"}` |

Ces deux réponses sont exactement celles attendues par les scénarios Gherkin et affichées
par l'interface web.

### 3.4. Page web pilotable

`src/main/resources/static/index.html` est servi automatiquement par Spring Boot. Les
identifiants `nom`, `email`, `ajouter`, `message`, `liste` et la classe `.etudiant` sont
les points d'accroche Selenium. La page charge la liste avec `GET /api/etudiants` et
affiche le message d'erreur renvoyé par l'API en cas d'échec.

## 4. Tests d'intégration JUnit 5

`EtudiantRepositoryTest` vérifie :

1. qu'un étudiant enregistré reçoit un identifiant et que le compteur vaut 1 ;
2. que deux étudiants ne peuvent pas partager le même email
   (`DataIntegrityViolationException`) ;
3. qu'un étudiant supprimé avec `deleteById` n'apparaît plus dans `findAll()`.

`GestionApplicationTests` vérifie que le contexte Spring démarre avec le profil `test`.

```bash
mvn -B test -Dtest='!RunCucumberTest'
```

Résultat local : **6 tests JUnit réussis** (3 tests de repository, 2 tests MockMvc,
1 test de démarrage).

## 5. Tests d'acceptation de l'API avec Cucumber

### 5.1. Scénarios Gherkin

`src/test/resources/features/etudiants_api.feature` contient :

- ajout d'un étudiant → `201` et liste à 1 ;
- refus d'un email déjà utilisé → `409` + « Cet email est déjà utilisé » ;
- refus d'un nom vide → `400` + « Le nom est obligatoire » ;
- plan de scénario pour deux emails invalides → `400`.

Le vocabulaire est en français (`# language: fr`, `Fonctionnalité`, `Contexte`,
`Scénario`, `Soit`, `Quand`, `Alors`, `Et`, `Plan du Scénario`, `Exemples`).

### 5.2. Configuration

`RunCucumberTest` est le point d'entrée découvert par Maven Surefire :

```java
@Suite
@IncludeEngines("cucumber")
@SelectClasspathResource("features")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME,
        value = "com.universite.gestion.cucumber")
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME,
        value = "pretty, html:target/cucumber-report/cucumber.html")
public class RunCucumberTest {
}
```

`CucumberSpringConfiguration` démarre l'application sur un port aléatoire avec le profil
`test`. `ApiSteps` utilise le `HttpClient` du JDK : aucune dépendance HTTP
supplémentaire n'est nécessaire. Les étapes `aucun étudiant n'est enregistré` et
`l'étudiant ... existe` sont partagées avec les tests Selenium.

```bash
mvn -B test -Dtest=RunCucumberTest
mvn -B test -Dtest=RunCucumberTest -Dcucumber.filter.tags='@api'
```

Le rapport HTML est généré dans `target/cucumber-report/cucumber.html`.

## 6. Tests d'interface avec Selenium

`UiSteps` ouvre Chrome en mode headless (`--headless=new`) avec `--no-sandbox` et
`--disable-dev-shm-usage`, puis utilise `WebDriverWait` plutôt que `Thread.sleep`.
Selenium Manager télécharge automatiquement le ChromeDriver correspondant au navigateur
installé.

Les scénarios `interface_web.feature` vérifient :

1. l'ajout d'un étudiant et son apparition dans la liste ;
2. l'affichage de « Cet email est déjà utilisé » pour un doublon ;
3. l'affichage de « Le nom est obligatoire » pour un nom vide.

En cas d'échec, une capture PNG est attachée au scénario et apparaît dans le rapport
Cucumber. La variable `app.baseUrl` permet de rejouer les mêmes étapes contre
l'application déployée sur Kubernetes (Atelier 7).

```bash
mvn -B test -Dtest=RunCucumberTest -Dcucumber.filter.tags='@ui'
mvn -B test -Dheadless=false -Dcucumber.filter.tags='@ui'   # navigateur visible
```

## 7. Pipeline d'intégration continue

`.github/workflows/ci.yml` définit deux jobs ordonnés :

| Job | Nom affiché | Rôle |
| --- | --- | --- |
| `unit` | Tests unitaires et d'intégration | `mvn -B test -Dtest='!RunCucumberTest'` |
| `acceptance` | Tests d'acceptation (API et interface) | `mvn -B test -Dtest=RunCucumberTest` + Chrome |

`acceptance` dépend de `unit` (`needs: unit`) : si un test rapide échoue, le navigateur
n'est pas lancé. Le rapport Cucumber et les rapports Surefire sont publiés en artefacts
avec `if: always()`, donc même en cas d'échec.

Le badge du README pointe vers ce workflow :

```markdown
![CI](https://github.com/yawsf1/tp5-gestion-etudiants/actions/workflows/ci.yml/badge.svg)
```

## 8. Protection des branches

Les branches `main` et `develop` exigent la réussite des deux vérifications :

- `Tests unitaires et d'intégration` ;
- `Tests d'acceptation (API et interface)`.

La protection a été configurée par l'API GitHub avec `strict: true` et
`enforce_admins: true`, sur `develop` comme sur `main` :

```bash
gh api --method PUT repos/yawsf1/tp5-gestion-etudiants/branches/develop/protection \
  --input protection.json
```

Une pull request rouge ne peut donc pas être fusionnée, même par un administrateur. La
vérification a été faite avec la pull request
[#2](https://github.com/yawsf1/tp5-gestion-etudiants/pull/2) : le job
`Tests unitaires et d'intégration` passe, le job `Tests d'acceptation (API et interface)`
échoue (`expected: <299> but was: <201>`), et `gh pr merge 2 --merge` est refusé avec
« the base branch policy prohibits the merge ». La pull request a ensuite été fermée sans
fusion et sa branche supprimée. Les sorties complètes sont dans
`preuves/tp6-protection-branches.txt` et `preuves/tp6-ci-echec.txt`.

## 9. Réponses aux questions

### Partie 2 — Tests JUnit

**Pourquoi H2 alors que l'application utilise PostgreSQL ?**
Pour rendre les tests rapides, reproductibles et autonomes : aucun conteneur PostgreSQL
n'est à démarrer, et le même `mvn test` fonctionne sur un poste, dans GitHub Actions ou
hors ligne. Le risque est un **écart de dialecte et de comportement** : types, collations,
contraintes, fonctions SQL, verrous et transactions peuvent différer. H2 en mode
`PostgreSQL` réduit cet écart mais ne le supprime pas ; il faut donc aussi tester
l'application contre PostgreSQL (Testcontainers ou conteneur de service en CI).

**Que ne teste pas `EtudiantRepositoryTest` ? Citez deux défauts qu'il laisse passer.**

1. La couche HTTP : un contrôleur qui renverrait `200` au lieu de `201`, un mauvais code
   `409`/`400`, ou un JSON mal sérialisé ne serait pas détecté.
2. La validation des entrées : un nom vide ou un email mal formé pourrait être accepté
   par l'API tant que la base l'accepte ; le test repository ne vérifie pas `@NotBlank`
   ni `@Email`.

Il ne teste pas non plus les transactions, les accès concurrents, la pagination ou les
spécificités PostgreSQL.

### Partie 5 — Pipeline

**Pourquoi les tests d'interface sont-ils dans un job distinct, exécuté après les tests
unitaires ?**
Pour respecter la pyramide : les tests rapides donnent un retour immédiat et peu coûteux.
Inutile de démarrer Chrome et de consommer plusieurs minutes de runner si la persistance
ou le contrôleur est déjà cassé. Le job séparé isole aussi les dépendances lourdes
(navigateur, ChromeDriver), rend les échecs plus lisibles et permet de publier un rapport
spécifique.

**Quel est l'effet sur l'équipe d'une pull request qui ne peut pas être fusionnée tant que
le pipeline est rouge ?**
La branche protégée reste toujours verte : les régressions sont corrigées avant
intégration, la revue porte sur un code déjà vérifié et la confiance dans `main` augmente.
En contrepartie, cela peut bloquer une urgence et impose un pipeline rapide et stable ;
il faut éviter les tests fragiles et prévoir une procédure explicite pour les cas
exceptionnels, plutôt que de contourner la protection.

**Un test d'interface échoue une fois sur dix sans raison apparente. Quelles pistes ?**

- attentes implicites ou `Thread.sleep` remplacés par des attentes explicites ;
- données de test partagées entre scénarios ou exécutions parallèles ;
- port ou base réutilisés, ordre des scénarios non déterministe ;
- versions Chrome/ChromeDriver incompatibles ou téléchargement du pilote instable ;
- lenteur du runner, manque de mémoire, animations ou éléments recouverts ;
- différence entre l'environnement local et la CI.

La bonne pratique est de capturer capture d'écran, page source et logs, de reproduire en
local, puis de corriger la cause. Un mécanisme de retry peut stabiliser temporairement,
mais ne doit pas masquer un vrai défaut.

### Exercices complémentaires

- Le test de suppression demandé a été ajouté à `EtudiantRepositoryTest`.
- Le projet pourrait évoluer vers Testcontainers PostgreSQL, JaCoCo, l'exécution
  parallèle des scénarios et la publication des rapports Surefire (déjà ajoutée ici).

## 10. Preuves

| Élément | Fichier ou lien |
| --- | --- |
| Tests JUnit locaux | `preuves/tp6-tests-junit.txt` |
| Tests Cucumber locaux | `preuves/tp6-tests-cucumber.txt` |
| Échec local volontaire | `preuves/tp6-echec-volontaire-local.txt` |
| Rapport Cucumber | `preuves/tp6-rapport-cucumber.png` |
| Scénario d'interface | `preuves/tp6-interface.png` |
| Pipeline réussi (PR #1) | [`preuves/tp6-ci-succes.txt`](../preuves/tp6-ci-succes.txt) — [run 48038806022](https://github.com/yawsf1/tp5-gestion-etudiants/actions/runs/48038806022) |
| Pipeline volontairement en échec (PR #2) | [`preuves/tp6-ci-echec.txt`](../preuves/tp6-ci-echec.txt) — [run 48044425934](https://github.com/yawsf1/tp5-gestion-etudiants/actions/runs/48044425934) |
| Livraison sur `main` (PR #4) | [`preuves/tp6-ci-main.txt`](../preuves/tp6-ci-main.txt) — [run 48045423017](https://github.com/yawsf1/tp5-gestion-etudiants/actions/runs/48045423017) |
| Protection des branches | [`preuves/tp6-protection-branches.txt`](../preuves/tp6-protection-branches.txt) |

Bilan du run vert : le job `Tests unitaires et d'intégration` dure 30 s, le job
`Tests d'acceptation (API et interface)` 39 s. Les artefacts `rapport-cucumber`
(289 056 octets) et `rapports-surefire` (8 481 octets) sont téléchargeables depuis le run
et conservés 90 jours.
