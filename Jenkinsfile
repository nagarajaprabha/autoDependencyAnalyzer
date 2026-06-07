// Guardian Analyzer — Jenkins pipeline
//
// Scans one or more git repositories for outdated/unmanaged dependencies
// using the guardian-analyzer CLI, optionally migrates them to Maven
// Guardian BOMs, and (optionally) publishes the resulting BOM POMs to
// JFrog Artifactory via the analyzer's `bom publish` command.
//
// Required Jenkins credentials (Manage Jenkins → Credentials):
//   jfrog-artifactory   — "Username with password" credential where the
//                         password field holds the JFrog access token
//                         (only needed when PUBLISH_BOM is enabled)
//
// @author Nagaraja
pipeline {
    agent any

    parameters {
        text(
            name: 'REPOSITORIES',
            defaultValue: '',
            description: '''Git repositories to analyze — one URL per line (or comma-separated).
Each repository must contain a pom.xml at its root. Example:
  https://github.com/myorg/order-service.git
  https://github.com/myorg/payment-service.git'''
        )
        choice(
            name: 'ACTION',
            choices: ['validate', 'analyze', 'migrate', 'batch'],
            description: 'guardian-analyzer command to run against each repository'
        )
        booleanParam(
            name: 'PUBLISH_BOM',
            defaultValue: false,
            description: 'After a successful "migrate", publish the generated BOM POM to JFrog Artifactory'
        )
        string(
            name: 'BOM_GROUP_ID',
            defaultValue: 'com.mycompany.guardian',
            description: 'groupId to publish generated BOMs under (used only when Publish BOM is enabled)'
        )
        string(
            name: 'BOM_VERSION',
            defaultValue: '',
            description: 'Version to tag published BOM artifacts with — required when Publish BOM is enabled'
        )
    }

    environment {
        JFROG_URL      = "${params.PUBLISH_BOM ? (env.JFROG_URL ?: 'https://mycompany.jfrog.io/artifactory') : ''}"
        JFROG_REPO_KEY = "${params.PUBLISH_BOM ? (env.JFROG_REPO_KEY ?: 'libs-release') : ''}"
    }

    stages {

        stage('Validate parameters') {
            steps {
                script {
                    if (!params.REPOSITORIES?.trim()) {
                        error 'REPOSITORIES is required — provide one or more git URLs (one per line or comma-separated).'
                    }
                    if (params.PUBLISH_BOM && !params.BOM_VERSION?.trim()) {
                        error 'BOM_VERSION is required when PUBLISH_BOM is enabled.'
                    }
                }
            }
        }

        stage('Build guardian-analyzer') {
            steps {
                sh 'mvn -q -DskipTests package'
            }
        }

        stage('Analyze repositories') {
            steps {
                script {
                    def repos = parseRepositories(params.REPOSITORIES)
                    echo "Found ${repos.size()} repositories to process with action '${params.ACTION}'"

                    def failures = []

                    repos.each { repoUrl ->
                        def repoName = repoUrl.tokenize('/').last().replace('.git', '')
                        def workDir  = "checkout/${repoName}"

                        stage("Analyze: ${repoName}") {
                            dir(workDir) {
                                git url: repoUrl
                            }

                            def exitCode = sh(
                                script: "java -jar target/guardian-analyzer.jar ${params.ACTION} ${workDir}/pom.xml --no-color",
                                returnStatus: true
                            )

                            if (exitCode != 0) {
                                echo "⚠ ${repoName}: '${params.ACTION}' reported issues (exit ${exitCode})"
                                failures << repoName
                            }

                            if (params.PUBLISH_BOM && params.ACTION == 'migrate') {
                                publishBom(workDir, repoName)
                            }
                        }
                    }

                    if (failures) {
                        unstable("Guardian found issues in: ${failures.join(', ')}")
                    }
                }
            }
        }
    }

    post {
        always {
            archiveArtifacts artifacts: 'checkout/**/pom.xml.guardian', allowEmptyArchive: true
        }
    }
}

/** Splits the REPOSITORIES parameter on commas and/or newlines, trimming blanks. */
def parseRepositories(String raw) {
    return raw.split(/[,\n\r]+/)*.trim().findAll { it }
}

/** Publishes the migrated BOM POM for a repository to JFrog Artifactory. */
def publishBom(String workDir, String repoName) {
    def bomFile = "${workDir}/pom.xml.guardian"
    if (!fileExists(bomFile)) {
        echo "⚠ ${repoName}: no migrated POM found at ${bomFile} — skipping BOM publish"
        return
    }

    withCredentials([usernamePassword(
            credentialsId: 'jfrog-artifactory',
            usernameVariable: 'JFROG_USERNAME',
            passwordVariable: 'JFROG_ACCESS_TOKEN')]) {
        sh """
          java -jar target/guardian-analyzer.jar bom publish ${bomFile} \
            --group-id ${params.BOM_GROUP_ID} \
            --artifact-id ${repoName}-bom \
            --bom-version ${params.BOM_VERSION}
        """
    }
}
