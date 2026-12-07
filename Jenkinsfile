pipeline {
    agent any

    parameters {
        string(name: 'DOCKER_REPO', defaultValue: 'your-dockerhub-username', description: 'Docker Hub user or org')
        string(name: 'NEXUS_URL', defaultValue: 'http://NEXUS_IP:8081', description: 'Nexus base URL')
    }

    environment {
        APP_VERSION = "1.0.${env.BUILD_NUMBER}"
        API_IMAGE   = "${params.DOCKER_REPO}/employee-api:1.0.${env.BUILD_NUMBER}"
        WEB_IMAGE   = "${params.DOCKER_REPO}/employee-web:1.0.${env.BUILD_NUMBER}"
        NEXUS_URL   = "${params.NEXUS_URL}"
    }

    stages {
        stage('Checkout') {
            steps { checkout scm }
        }

        stage('Build and Test') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'nexus-creds', usernameVariable: 'NEXUS_USER', passwordVariable: 'NEXUS_PASS')]) {
                    dir('backend') {
                        sh 'mvn -B -s settings.xml org.codehaus.mojo:versions-maven-plugin:2.18.0:set -DnewVersion=$APP_VERSION'
                        sh 'mvn -B -s settings.xml clean verify'
                    }
                }
            }
            post {
                always { junit 'backend/target/surefire-reports/*.xml' }
            }
        }

        stage('SonarQube Analysis') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'nexus-creds', usernameVariable: 'NEXUS_USER', passwordVariable: 'NEXUS_PASS')]) {
                    withSonarQubeEnv('sonarqube') {
                        dir('backend') {
                            sh 'mvn -B -s settings.xml org.sonarsource.scanner.maven:sonar-maven-plugin:5.1.0.4751:sonar'
                        }
                    }
                }
            }
        }

        stage('Quality Gate') {
            steps {
                timeout(time: 10, unit: 'MINUTES') {
                    waitForQualityGate abortPipeline: true
                }
            }
        }

        stage('Publish to Nexus') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'nexus-creds', usernameVariable: 'NEXUS_USER', passwordVariable: 'NEXUS_PASS')]) {
                    dir('backend') {
                        sh 'mvn -B -s settings.xml deploy -DskipTests -Dnexus.url=$NEXUS_URL'
                    }
                }
            }
        }

        stage('Docker Build') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'nexus-creds', usernameVariable: 'NEXUS_USER', passwordVariable: 'NEXUS_PASS')]) {
                    sh '''
                      rm -rf image && mkdir image
                      curl -fsSL -u "$NEXUS_USER:$NEXUS_PASS" -o image/app.jar \
                        "$NEXUS_URL/repository/maven-releases/com/example/employee-api/$APP_VERSION/employee-api-$APP_VERSION.jar"
                      docker build -t "$API_IMAGE" -f backend/Dockerfile.ci image
                      docker build -t "$WEB_IMAGE" frontend
                    '''
                }
            }
        }

        stage('Docker Push') {
            steps {
                withCredentials([usernamePassword(credentialsId: 'docker-creds', usernameVariable: 'DOCKER_USER', passwordVariable: 'DOCKER_PASS')]) {
                    sh '''
                      echo "$DOCKER_PASS" | docker login -u "$DOCKER_USER" --password-stdin
                      docker push "$API_IMAGE"
                      docker push "$WEB_IMAGE"
                    '''
                }
            }
        }

        stage('Deploy to Kubernetes') {
            steps {
                withCredentials([file(credentialsId: 'kubeconfig', variable: 'KUBECONFIG')]) {
                    sh '''
                      kubectl kustomize k8s \
                        | sed -e "s|image: employee-api:latest|image: $API_IMAGE|" \
                              -e "s|image: employee-web:latest|image: $WEB_IMAGE|" \
                        | kubectl apply -f -
                      kubectl -n three-tier rollout status statefulset/mysql --timeout=300s
                      kubectl -n three-tier rollout status deployment/backend --timeout=300s
                      kubectl -n three-tier rollout status deployment/frontend --timeout=180s
                    '''
                }
            }
        }
    }

    post {
        always { sh 'docker logout || true' }
        success { echo "Deployed version ${env.APP_VERSION}" }
        failure { echo 'Pipeline failed - check the stage logs' }
    }
}
