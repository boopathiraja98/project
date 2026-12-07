# 3-Tier Application: Docker, Kubernetes, Maven, SonarQube, Nexus, Jenkins

## 1. Architecture

```
                 Browser
                    |
        +-----------v-----------+
Tier 1  |  Frontend (Nginx)     |  NodePort 30080, 2 pods
        +-----------+-----------+
                    |  /api
        +-----------v-----------+
Tier 2  |  Backend (Spring Boot)|  ClusterIP 8080, 2-5 pods (HPA)
        +-----------+-----------+
                    |  3306
        +-----------v-----------+
Tier 3  |  Database (MySQL 8.4) |  StatefulSet + 5Gi volume
        +-----------------------+

CI/CD flow:
Git -> Jenkins -> Maven test -> SonarQube -> Quality Gate -> Nexus (JAR)
    -> Docker build (JAR from Nexus) -> Docker Hub -> Kubernetes
```

| Tool | Job in this project |
|---|---|
| Maven | Compiles, tests and packages the Java code |
| JaCoCo | Measures how much code the tests cover |
| SonarQube | Checks bugs, vulnerabilities, code smells and coverage |
| Nexus | Stores each built JAR with a version, and caches dependencies |
| Docker | Packages each tier as an image |
| Kubernetes | Runs, scales and heals the containers |
| Jenkins | Automates all the steps |

Maven builds the code. SonarQube does the code quality check.

## 2. Folder structure

```
three-tier-app/
├── backend/            Java API, pom.xml, settings.xml, Dockerfile, Dockerfile.ci
├── frontend/           index.html, nginx.conf, Dockerfile
├── k8s/                Kubernetes manifests
├── tools/              SonarQube + Nexus (docker compose)
├── docker-compose.yml  Run the app locally
├── Jenkinsfile         CI/CD pipeline
└── .env.example        Passwords template
```

## 3. Servers needed

| Server | Suggested EC2 | Software | Ports to open (your IP only) |
|---|---|---|---|
| Jenkins | t3.large, 30 GB | Java 21, Jenkins, Maven 3.9, Docker, kubectl, git, curl | 22, 8080 |
| Tools | t3.large (8 GB RAM), 40 GB | Docker + Compose | 22, 9000, 8081 |
| Kubernetes | EKS (2 x t3.medium) or Minikube | kubectl | 30080 |

Jenkins must reach ports 9000 and 8081 on the tools server, and SonarQube must reach Jenkins on 8080 (for the webhook). Add those security group rules too.

Ubuntu install for the Jenkins server (install Jenkins itself from jenkins.io's Linux guide):

```bash
sudo apt update
sudo apt install -y openjdk-21-jdk maven docker.io git curl
mvn -version                      # should show Maven 3.9.x
sudo usermod -aG docker jenkins   # after installing Jenkins
sudo systemctl restart jenkins
```

## 4. Step 1: Run locally with Docker

```bash
cd three-tier-app
cp .env.example .env              # edit the passwords
docker compose up -d --build
docker compose ps
```

Open `http://<server-ip>:8085`, add an employee, then delete it.

```bash
curl http://localhost:8085/api/employees
docker compose logs -f backend
docker compose down               # add -v to also delete the data
```

## 5. Step 2: Start SonarQube and Nexus

On the tools server:

```bash
sudo sysctl -w vm.max_map_count=524288
echo "vm.max_map_count=524288" | sudo tee /etc/sysctl.d/99-sonarqube.conf
sudo sysctl -w fs.file-max=131072

cd three-tier-app/tools
cp ../.env.example .env           # edit SONAR_DB_PASSWORD
docker compose up -d
```

Wait 2-5 minutes.

### SonarQube (`http://<tools-ip>:9000`)
1. Log in with `admin` / `admin` and set a new password.
2. **My Account > Security > Generate Token** (type: Global Analysis). Copy it.
3. **Administration > Configuration > Webhooks > Create**:
   URL `http://<jenkins-ip>:8080/sonarqube-webhook/` (keep the last slash).

### Nexus (`http://<tools-ip>:8081`)
1. Get the first password:
   ```bash
   docker compose exec nexus cat /nexus-data/admin.password
   ```
2. Log in as `admin`, set a new password, and accept the Community Edition licence.
3. Check **Repositories**: `maven-releases`, `maven-snapshots`, `maven-public` exist by default.

For real projects, create a separate CI user with limited rights instead of using `admin`.

## 6. Step 3: Try Maven by hand (optional)

```bash
cd backend
export NEXUS_URL=http://<tools-ip>:8081
export NEXUS_USER=admin
export NEXUS_PASS='<password>'

mvn -s settings.xml clean verify                      # test + coverage
mvn -s settings.xml org.sonarsource.scanner.maven:sonar-maven-plugin:5.1.0.4751:sonar \
    -Dsonar.host.url=http://<tools-ip>:9000 -Dsonar.token=<token>
mvn -s settings.xml deploy -Dnexus.url=$NEXUS_URL     # upload to Nexus
```

The version `1.0.0-SNAPSHOT` goes to `maven-snapshots`. Jenkins sets `1.0.<build number>`, which goes to `maven-releases`.

## 7. Step 4: Prepare Kubernetes

### Option A: EKS
```bash
eksctl create cluster --name three-tier --region ap-south-1 \
  --nodes 2 --node-type t3.medium
```
Also required:
- **Amazon EBS CSI driver** add-on with its IAM permissions, and a default StorageClass. Without these the MySQL pod stays `Pending`.
- **Metrics Server**, for autoscaling.
- Network policy support enabled in the VPC CNI add-on, otherwise the NetworkPolicy files have no effect.

EKS is billed by the hour. Delete it after practice: `eksctl delete cluster --name three-tier --region ap-south-1`

### Option B: Minikube (free)
```bash
minikube start --cpus 4 --memory 6g --cni calico
minikube addons enable metrics-server
```

### Create the secret (once, both options)
```bash
kubectl apply -f k8s/namespace.yaml
kubectl -n three-tier create secret generic db-secret \
  --from-literal=DB_PASSWORD='ChangeMeApp123' \
  --from-literal=MYSQL_ROOT_PASSWORD='ChangeMeRoot123'
```
The secret is created by command so that passwords never go into Git.

### Manual deploy on Minikube (to test without Jenkins)
```bash
docker compose build
minikube image load employee-api:latest
minikube image load employee-web:latest
kubectl apply -k k8s
kubectl -n three-tier get pods -w
minikube service frontend -n three-tier --url
```

## 8. Step 5: Configure Jenkins

**Plugins:** Pipeline, Git, JUnit, Credentials Binding, SonarQube Scanner.

**Credentials** (Manage Jenkins > Credentials):

| ID | Kind | Value |
|---|---|---|
| `nexus-creds` | Username with password | Nexus user |
| `docker-creds` | Username with password | Docker Hub user + access token |
| `kubeconfig` | Secret file | your kubeconfig file |
| `sonar-token` | Secret text | SonarQube token |

For EKS, the Jenkins server also needs the AWS CLI and an IAM role that has access to the cluster, because the EKS kubeconfig calls `aws` to log in.

**SonarQube server** (Manage Jenkins > System > SonarQube servers):
Name `sonarqube` (exactly), URL `http://<tools-ip>:9000`, token `sonar-token`.

**Pipeline job:** New Item > Pipeline > *Pipeline script from SCM* > Git > your repo > Script path `Jenkinsfile`.

Push the code:
```bash
git init
git add .
git commit -m "3-tier application"
git branch -M main
git remote add origin https://github.com/<you>/three-tier-app.git
git push -u origin main
```

Edit the `DOCKER_REPO` and `NEXUS_URL` defaults in the `Jenkinsfile`. The first run only registers the parameters with their defaults, so set them before pushing.

Docker Hub repositories `employee-api` and `employee-web` should be public. For private ones, add an `imagePullSecrets` entry to both Deployments.

## 9. Step 6: Verify

```bash
kubectl -n three-tier get pods,svc,pvc,hpa
kubectl -n three-tier logs deploy/backend
```
Open `http://<node-ip>:30080`.

Also check: the project in SonarQube shows **Passed**, and Nexus > Browse > `maven-releases` shows `com/example/employee-api/1.0.x`.

Roll back a bad release:
```bash
kubectl -n three-tier rollout undo deployment/backend
```

## 10. Troubleshooting

| Problem | Cause and fix |
|---|---|
| SonarQube container keeps restarting | Set `vm.max_map_count` (Step 2); check `docker compose logs sonarqube` |
| Quality Gate stage times out | Webhook missing or Jenkins port not reachable from SonarQube |
| Nexus `401 Unauthorized` | Wrong `nexus-creds`, or server `id` differs between `pom.xml` and `settings.xml` |
| Maven cannot download dependencies | Licence not accepted in Nexus, or wrong `NEXUS_URL` |
| `permission denied` on docker | Add `jenkins` user to `docker` group and restart Jenkins |
| `ImagePullBackOff` | Wrong image name, or private repo without pull secret |
| MySQL pod `Pending` | No StorageClass / EBS CSI driver |
| Backend not `Ready` | Cannot reach MySQL; check secret and `kubectl logs` |
| MySQL `Access denied` after changing password | Old volume keeps the old password; delete the PVC (this deletes data) |

## 11. Before using in production

- Add HTTPS with a load balancer or Gateway API.
- Use Amazon RDS instead of MySQL inside the cluster.
- Keep secrets in AWS Secrets Manager (External Secrets Operator).
- Scan images with Trivy.
- Pin exact image versions.
- Add authentication to the API.
