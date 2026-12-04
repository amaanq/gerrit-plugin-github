load("//tools/bzl:maven_jar.bzl", "maven_jar")

JENKINS = "JENKINS:"

def external_plugin_deps():
    maven_jar(
        name = "github-api",
        artifact = "org.kohsuke:github-api:1.316",
        sha1 = "90ea530f3aeceb46be27b924ae25b4b7b2388c9d",
    )

    maven_jar(
        name = "velocity",
        artifact = "org.apache.velocity:velocity-engine-core:2.3",
        sha1 = "e2133b723d0e42be74880d34de6bf6538ea7f915",
    )

    maven_jar(
        name = "jackson-core",
        artifact = "com.fasterxml.jackson.core:jackson-core:2.15.2",
        sha1 = "a6fe1836469a69b3ff66037c324d75fc66ef137c",
    )

    maven_jar(
        name = "jackson-databind",
        artifact = "com.fasterxml.jackson.core:jackson-databind:2.15.2",
        sha1 = "9353b021f10c307c00328f52090de2bdb4b6ff9c",
    )

    maven_jar(
        name = "jackson-annotations",
        artifact = "com.fasterxml.jackson.core:jackson-annotations:2.15.2",
        sha1 = "4724a65ac8e8d156a24898d50fd5dbd3642870b8",
    )

    maven_jar(
        name = "bridge-method-annotation",
        artifact = "com.infradna.tool:bridge-method-annotation:1.29",
        repository = JENKINS,
        sha1 = "55dd67d0578d107697803a95cb9c235a9bd83ec1",
    )
