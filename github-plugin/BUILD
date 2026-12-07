load(
    "@com_googlesource_gerrit_bazlets//:gerrit_plugin.bzl",
    "gerrit_plugin",
    "gerrit_plugin_tests",
)
load("@rules_java//java:defs.bzl", "java_library")

# Path prefix of this plugin's packages: "plugins/github/" when built in the
# Gerrit source tree, empty when built standalone.
PLUGIN_PREFIX = package_name().removesuffix("github-plugin")

# The replication plugin API comes from the replication plugin in the Gerrit
# source tree, or from the replication plugin sources when built standalone.
REPLICATION_API = (
    "//plugins/replication:replication-api__plugin" if module_name() == "gerrit" else "@replication//:replication-api"
)

gerrit_plugin(
    name = "github-plugin",
    srcs = glob(["src/main/java/**/*.java"]),
    dir_name = "github",
    manifest_entries = [
        "Gerrit-PluginName: github-plugin",
        "Gerrit-Module: com.googlesource.gerrit.plugins.github.GuiceModule",
        "Gerrit-HttpModule: com.googlesource.gerrit.plugins.github.GuiceHttpModule",
        "Gerrit-InitStep: com.googlesource.gerrit.plugins.github.InitGitHub",
        "Implementation-Title: GitHub plugin",
        "Implementation-Vendor: sin-ack",
        "Implementation-URL: https://github.com/sin-ack/gerrit-plugin-github",
    ],
    resource_jars = ["//%sgithub-plugin/web:github-plugin" % PLUGIN_PREFIX],
    resources = glob(["src/main/resources/**/*"]),
    deps = [
        ":replication-api",
        "//%sgithub-oauth:github-oauth-lib" % PLUGIN_PREFIX,
        "@sunbird-gerrit-plugins//opengraph:api",
        "@github_plugin_deps//:org_apache_velocity_velocity_engine_core",
        "@github_plugin_deps//:org_kohsuke_github_api",
    ],
)

gerrit_plugin_tests(
    name = "github-plugin_tests",
    srcs = glob(["src/test/java/**/*.java"]),
    tags = ["github"],
    deps = [
        ":github-plugin__plugin",
        "//%sgithub-oauth:github-oauth-lib" % PLUGIN_PREFIX,
        "@github_plugin_deps//:org_kohsuke_github_api",
        REPLICATION_API,
    ],
)

java_library(
    name = "replication-api",
    neverlink = True,
    exports = [REPLICATION_API],
)
