# Atelier 7 — Chaîne CI/CD complète avec Kubernetes

## 1. Objectif

L'application `gestion-etudiants` est testée depuis l'Atelier 6. Cet atelier la déploie
sur Kubernetes, publie automatiquement son image sur GitHub Container Registry (GHCR),
puis vérifie l'image réellement publiée dans un cluster Minikube éphémère. Il termine par
une livraison versionnée (`v1.0.0`, puis `v1.1.0`) et par une expérience d'échec
volontaire de la sonde de disponibilité.

## 2. Correspondance Docker Compose → Kubernetes

| Docker Compose (Atelier 5) | Kubernetes (Atelier 7) |
| --- | --- |
| service `web` | `Deployment` + `Service` `web` |
| service `db` | `StatefulSet` + `Service` `db` |
| volume `donnees_postgres` | `PersistentVolumeClaim` via `volumeClaimTemplates` |
| fichier `.env` | `Secret` `db-credentials` |
| variables `environment` | `ConfigMap` `web-config`, `envFrom`, `secretKeyRef` |
| `healthcheck` | `startupProbe`, `readinessProbe`, `livenessProbe` |
| `depends_on` | `initContainer` `attendre-la-base` |
| `ports: 8080:8080` | `Service` + `kubectl port-forward` |
| `restart: unless-stopped` | contrôleur du `Deployment` |

## 3. Architecture de la chaîne

```text
Développeur
   │ push / pull request
   ▼
GitHub Actions
   ├── unit          : JUnit 5 (H2)
   ├── acceptance    : Cucumber API + Selenium headless
   ├── image         : build Docker → GHCR (sha-<commit>, 1.0.0/1.1.0, latest)
   └── deploy-k8s    : Minikube éphémère → kubectl apply → rollout status → smoke test
                                            │
                                            ▼
                              cluster détruit après le job
```

Sur une pull request, seuls `unit` et `acceptance` s'exécutent. Le job `image` est limité
aux pushes sur `main` et aux tags `v*` ; `deploy-k8s` dépend de `image`. La livraison vers
un vrai environnement de production reste hors du périmètre : le cluster de validation
est éphémère.

## 4. Manifestes Kubernetes

Le dossier `k8s/` contient trois fichiers appliqués dans l'ordre alphabétique.

### 4.1. `00-namespace.yaml`

Isole tous les objets dans l'espace de noms `etudiants`.

### 4.2. `10-db.yaml`

- `Service` `db` : adresse DNS stable `db:5432`, non exposée hors du cluster.
- `StatefulSet` `db` : une réplique PostgreSQL 16, identité stable `db-0`.
- `envFrom` vers le `Secret` `db-credentials` (base, utilisateur, mot de passe).
- `PGDATA=/var/lib/postgresql/data/pgdata` pour utiliser un sous-dossier du volume.
- `readinessProbe` `pg_isready` : la base n'est déclarée prête qu'après acceptation des
  connexions.
- `volumeClaimTemplates` `donnees` : PVC de 1 Gi conservé avec le Pod et le StatefulSet.

Le Secret n'est jamais versionné : il est créé directement dans le cluster.

### 4.3. `20-web.yaml`

- `ConfigMap` `web-config` : `DB_URL=jdbc:postgresql://db:5432/universite`.
- `Deployment` `web` : 2 répliques, `RollingUpdate` avec `maxUnavailable: 0` et
  `maxSurge: 1`.
- `initContainer` `attendre-la-base` : équivalent du `depends_on` de Compose.
- `env` : `DB_USERNAME` et `DB_PASSWORD` lus par `secretKeyRef`.
- `startupProbe` sur `/actuator/health/liveness` : jusqu'à 150 s pour démarrer.
- `readinessProbe` sur `/actuator/health/readiness` : inclut PostgreSQL depuis
  `management.endpoint.health.group.readiness.include=readinessState,db`.
- `livenessProbe` sur `/actuator/health/liveness` : ne dépend pas de la base.
- `resources` et `securityContext` : exécution non root (`10001`), sans élévation de
  privilèges.
- `Service` `web` : port 8080, accessible localement par `kubectl port-forward`.

L'image est `ghcr.io/yawsf1/tp5-gestion-etudiants`. En local, elle est chargée dans
Minikube avec `minikube image load` ; dans la CI, un `imagePullSecret` construit à partir
du `GITHUB_TOKEN` permet au cluster éphémère de tirer l'image privée.

## 5. Déploiement sur le Minikube local

```bash
docker compose down
minikube start --driver=docker --cpus=2 --memory=2560
docker build -t ghcr.io/yawsf1/tp5-gestion-etudiants:latest .
docker tag ghcr.io/yawsf1/tp5-gestion-etudiants:latest \
  ghcr.io/yawsf1/tp5-gestion-etudiants:1.0.0
minikube image load ghcr.io/yawsf1/tp5-gestion-etudiants:latest
minikube image load ghcr.io/yawsf1/tp5-gestion-etudiants:1.0.0

kubectl apply -f k8s/00-namespace.yaml
kubectl -n etudiants create secret generic db-credentials \
  --from-literal=POSTGRES_DB=universite \
  --from-literal=POSTGRES_USER=appuser \
  --from-literal=POSTGRES_PASSWORD='MotDePasse_TP_2026'
kubectl apply -f k8s/
kubectl -n etudiants get pods --watch
kubectl -n etudiants get all
kubectl -n etudiants get pvc
```

Le poste de développement ne dispose que de 7,6 Go de mémoire, déjà partiellement utilisés :
Minikube a donc été démarré avec 2 Go et demi (2 CPU) au lieu des 4 Go du sujet. Les
manifestes restent identiques ; seule la taille du nœud local change.

L'accès se fait ensuite avec :

```bash
kubectl -n etudiants port-forward svc/web 8090:8080
curl http://localhost:8090/actuator/health
curl -i -X POST http://localhost:8090/api/etudiants \
  -H "Content-Type: application/json" \
  -d '{"nom":"Sara Alaoui","email":"sara@univ.ma"}'
curl http://localhost:8090/api/etudiants
```

### 5.1. Persistance

La suppression de `db-0` fait recréer le Pod par le StatefulSet. Le PVC `donnees-db-0`
est réattaché et l'étudiant ajouté est toujours présent.

### 5.2. Auto-réparation et mise à l'échelle

La suppression de plusieurs Pods `web` est compensée par le ReplicaSet. Le passage à
3 répliques crée un troisième Pod sans interruption du Service.

### 5.3. Mise à jour progressive et retour arrière

Une image inexistante laisse le nouveau Pod en `ImagePullBackOff`, mais les anciens Pods
restent prêts et continuent de servir grâce à `maxUnavailable: 0`. Le retour arrière
utilise `kubectl rollout undo deployment/web`, qui s'appuie sur l'historique des
ReplicaSets conservé par le Deployment.

### 5.4. Panne de la base

Avec `kubectl -n etudiants scale statefulset/db --replicas=0`, les Pods `web` passent
`READY 0/1` : la `readinessProbe` inclut `db` et les retire du Service. La
`livenessProbe` reste verte, donc les conteneurs ne sont pas redémarrés en boucle. Après
`--replicas=1`, les Pods redeviennent prêts et les requêtes aboutissent.

### 5.5. Résultats mesurés

- Cluster : Minikube v1.39.0, Kubernetes v1.37.0, un nœud `Ready`, 2 CPU et 2,5 Go.
- Déploiement : `db-0` et deux Pods `web-759cfdb8b9-*`, tous `1/1 Running` ; PVC
  `donnees-db-0` lié, 1 Gi, `ReadWriteOnce`.
- Persistance : l'étudiant `Sara Alaoui` (id 1) est toujours présent après suppression de
  `db-0` et recréation du Pod.
- Auto-réparation : les deux Pods `web` supprimés sont recréés ; le passage à 3 répliques
  donne trois Pods prêts.
- Mise à jour en échec : le Pod `web-5bb465bfc7-*` reste en `ErrImagePull` /
  `ImagePullBackOff` pendant que les trois anciens Pods répondent encore (`HTTP 200`).
  `rollout undo` restaure l'image `latest` et l'historique passe des révisions 3-4 à 4-5.
- Panne de base : les trois Pods `web` passent `0/1`, la liste des Endpoints du Service
  `web` est vide, aucune redémarrage n'est compté (`RESTARTS 0`), et le service revient à
  la normale après redémarrage de PostgreSQL.

## 6. Pipeline : image GHCR et cluster éphémère

### 6.1. Job `image`

- Déclenché uniquement sur `push` vers `main` ou sur un tag `v*`.
- `permissions: packages: write` limité à ce job.
- Connexion à `ghcr.io` avec `GITHUB_TOKEN`, aucun mot de passe stocké.
- `docker/metadata-action` produit :
  - `sha-<hash complet>` pour identifier exactement le commit ;
  - `1.0.0` / `1.1.0` pour les tags Git `v1.0.0` / `v1.1.0` ;
  - `latest` uniquement depuis la branche par défaut.
- `docker/build-push-action` construit et publie l'image.

### 6.2. Job `deploy-k8s`

1. démarrage d'un Minikube à 2 CPU et 4 Go dans le runner ;
2. création du namespace, du Secret PostgreSQL aléatoire et du secret de tirage GHCR ;
3. `kubectl apply -f k8s/` puis `kubectl set image` avec l'étiquette
   `sha-<commit>` exactement publiée par le job précédent ;
4. `rollout status` sur le StatefulSet puis le Deployment : le job échoue si le
   déploiement n'aboutit pas ;
5. `port-forward` et `curl` sur `/actuator/health/readiness` ;
6. smoke test Cucumber + Selenium avec `-Dapp.baseUrl=http://localhost:8080` ;
7. diagnostic (`get pods`, `describe`, `logs`) si une étape échoue ;
8. publication du rapport `rapport-smoke`, même en cas d'échec.

Le smoke test est un parcours minimal : ajout d'un étudiant avec un email unique, puis
vérification de son apparition dans la liste. Il ne dépend d'aucun état initial.

## 7. Livraison versionnée

| Version | Contenu | Image |
| --- | --- | --- |
| `v1.0.0` | première version déployable sur Kubernetes | `1.0.0`, `sha-<commit>`, `latest` |
| `v1.1.0` | titre de l'interface « Gestion des étudiants - v1.1 » | `1.1.0`, `sha-<commit>` |

Chaque tag déclenche les quatre jobs. Le déploiement local d'une version se fait avec
`kubectl set image deployment/web web=ghcr.io/yawsf1/tp5-gestion-etudiants:<version>`
(après chargement de l'image dans Minikube), puis `kubectl rollout status`. Le retour à
la version précédente utilise `kubectl rollout undo deployment/web`.

## 8. Expérience d'échec volontaire de la readinessProbe

Le chemin de la `readinessProbe` est remplacé par `/actuator/inexistant` sur une branche,
puis fusionné vers `main`. Les jobs `unit`, `acceptance` et `image` restent verts, mais
`deploy-k8s` échoue à l'étape « Attendre le déploiement » : les nouveaux Pods ne passent
jamais `READY`, le `rollout status` dépasse son délai. L'étape de diagnostic collecte
`get pods`, `describe pods` et les journaux. Le chemin est ensuite rétabli et le pipeline
redevient vert.

## 9. Réponses aux questions

### Partie 1 — Découverte de Kubernetes

**Qu'est-il arrivé au Pod supprimé ? Qui l'a recréé ?**
Le Pod a été supprimé, mais le `Deployment` ne gère pas directement les Pods : il pilote
un `ReplicaSet`, qui compare en permanence le nombre de répliques désiré au nombre
observé. Le contrôleur du ReplicaSet a donc créé un nouveau Pod. Le planificateur l'a
placé sur le nœud disponible et le kubelet a démarré ses conteneurs.

**Différence entre « je lance un conteneur » et « je déclare l'état souhaité » ?**
Avec Docker, on exécute une commande impérative : le conteneur tourne jusqu'à son arrêt,
et c'est à l'opérateur de le relancer. Kubernetes est déclaratif : on décrit l'état
attendu (2 répliques, image, ressources, sondes) et les contrôleurs réconcilient en
continu l'état réel avec cet état. Ils recréent les Pods, remplacent une image, font des
mises à jour progressives et exposent un état observable.

### Partie 2 — Publication de l'image

**Pourquoi déployer `sha-<commit>` plutôt que `latest` ?**
`sha-<commit>` est immuable et relié au code exact qui a passé les tests. `latest` est une
étiquette mobile : elle peut pointer vers un autre build entre la publication et le
déploiement, ce qui rend le déploiement non reproductible et complique l'audit et le
retour arrière. Le SHA permet de savoir précisément quelle version tourne.

**Pourquoi l'image n'est-elle pas publiée lors d'une pull request ?**
Une pull request n'est pas encore validée ni fusionnée. Publier son image polluerait le
registre avec des artefacts non approuvés, consommerait du stockage et pourrait être
utilisé par erreur. La publication est donc réservée aux commits intégrés à `main` et aux
tags de version, après le succès de `unit` et `acceptance`.

### Partie 3 — Manifestes

**Pourquoi PostgreSQL est-il un StatefulSet et l'application un Deployment ?**
PostgreSQL est une application avec état : il lui faut une identité réseau stable
(`db-0`), un volume dédié qui survive au Pod et un démarrage/arrêt ordonné. Le
`StatefulSet` garantit ces propriétés via `serviceName` et `volumeClaimTemplates`.
L'application Spring Boot est sans état : ses répliques sont interchangeables, peuvent
être créées ou supprimées dans n'importe quel ordre, ce qui correspond au `Deployment`.

**Différence entre readinessProbe et livenessProbe ? Que se passerait-il si la
livenessProbe interrogeait aussi la base ?**
La readiness indique si le Pod peut recevoir du trafic ; en cas d'échec, Kubernetes le
retire des Endpoints du Service sans le tuer. La liveness indique si le processus est
vivant ou bloqué ; en cas d'échec répété, le kubelet redémarre le conteneur. Si la
liveness interrogeait la base, une panne PostgreSQL rendrait tous les Pods `web`
"malades" : ils seraient redémarrés en boucle, alors que le redémarrage ne répare pas la
base. Cela provoquerait une panne en cascade et empêcherait le retour automatique à la
normale. La liveness doit rester locale au processus.

**Pourquoi le mot de passe n'est-il pas dans `20-web.yaml` ?**
Parce qu'un manifeste versionné serait lisible par toute personne ayant accès au dépôt et
resterait dans l'historique Git. Le mot de passe est créé dans un `Secret` du cluster et
injecté par `secretKeyRef`. Un Secret Kubernetes est seulement encodé en base64, pas
chiffré : il faut restreindre les droits RBAC, activer le chiffrement au repos et, en
production, utiliser un gestionnaire de secrets externe.

### Partie 4 — Exploitation

**Pourquoi une mise à jour avec une image inexistante n'a-t-elle pas interrompu le
service ?**
La stratégie `RollingUpdate` avec `maxUnavailable: 0` et `maxSurge: 1` crée d'abord un
nouveau Pod sans retirer d'ancien. Le nouveau Pod reste en `ImagePullBackOff` et n'est
jamais prêt ; le Deployment ne poursuit donc pas la mise à jour. Les anciens Pods,
toujours prêts, restent dans les Endpoints du Service et continuent de répondre.

**Quelle commande permet de revenir à la version précédente ? Où est conservé
l'historique ?**
`kubectl rollout undo deployment/web`. L'historique est conservé par le Deployment sous
forme de ReplicaSets conservés, annotés avec `deployment.kubernetes.io/revision`.
`kubectl rollout history deployment/web` liste les révisions disponibles.

**Que se passe-t-il pour les données si on exécute `kubectl delete statefulset db` ? Et
`kubectl delete pvc donnees-db-0` ?**
Supprimer le StatefulSet supprime ses Pods, mais pas les PVC créés par
`volumeClaimTemplates` : `donnees-db-0` reste et les données sont conservées. Si on
recrée le StatefulSet, il réutilise le PVC. En revanche, supprimer le PVC
`donnees-db-0` supprime la demande de volume (et, selon la politique de récupération du
volume, ses données) : l'étudiant enregistré est perdu. Il faut donc sauvegarder la base
avant toute suppression de PVC.

### Partie 5 — Pipeline

**Pourquoi le pipeline utilise-t-il `sha-<commit>` et pas `latest` ?**
Pour déployer exactement l'image construite et testée par ce pipeline, et non une image
mobile qui aurait pu changer. Cela rend le test de fumée représentatif du commit, permet
de corréler un incident à un SHA et rend le déploiement reproductible.

**Ce pipeline réalise-t-il du déploiement continu ? Justifier.**
Non. Il réalise de l'intégration continue et de la livraison continue d'images : chaque
version validée est publiée et testée dans un cluster Minikube éphémère, puis le cluster
est détruit. Il n'y a pas de mise à jour automatique d'un environnement de production
persistant. Un vrai déploiement continu demanderait un cluster cible stable, des
identifiants de déploiement, une stratégie de migration de base et un contrôle de
production.

**Différence entre un test d'acceptation et un smoke test ?**
Le test d'acceptation vérifie le comportement métier complet (règles, codes HTTP,
validation, parcours interface) sur l'application de test, avec plusieurs scénarios
positifs et négatifs. Le smoke test est un contrôle minimal et rapide sur l'artefact
réellement déployé : il vérifie que l'application démarre, que le réseau et la base
fonctionnent et qu'un parcours nominal aboutit. Il détecte les problèmes de déploiement
et de configuration, pas les régressions fonctionnelles fines.

## 10. Preuves

Les preuves sont regroupées dans `preuves/` et dans les runs GitHub Actions :

| Élément | Fichier ou lien |
| --- | --- |
| Manifestes | `k8s/00-namespace.yaml`, `k8s/10-db.yaml`, `k8s/20-web.yaml` |
| Smoke test | `src/test/resources/features/smoke.feature` |
| Découverte (déploiement nginx, auto-réparation, mise à l'échelle) | `preuves/tp7-decouverte.txt` |
| Pipeline à quatre jobs verts | `preuves/tp7-ci-succes.txt` + `preuves/tp7-pipeline.png` |
| Étiquettes GHCR | `preuves/tp7-ghcr-tags.txt` |
| Déploiement local | `preuves/tp7-kubectl-get-all.txt` |
| Persistance | `preuves/tp7-persistance.txt` |
| Auto-réparation et mise à l'échelle | `preuves/tp7-auto-reparation.txt` |
| Retour arrière | `preuves/tp7-rollback.txt` |
| Versions `1.0.0` et `1.1.0` | `preuves/tp7-versions.txt` + `preuves/tp7-interface-v11.png` |
| Panne de la base et readiness | `preuves/tp7-panne-db.txt` |
| Échec volontaire de la readinessProbe | `preuves/tp7-echec-readiness.txt` + `preuves/tp7-pipeline-echec.png` |
| Diagnostic du pipeline en échec | `preuves/tp7-diagnostic.txt` |

Les détails mesurés (durées des jobs, noms des Pods, révisions) sont ajoutés après
l'exécution.
