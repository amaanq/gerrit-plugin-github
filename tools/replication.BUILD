# Builds the replication plugin API from the replication plugin sources, for
# building the github plugin outside of the Gerrit source tree. The API is
# provided by the replication plugin at runtime, hence it is neverlink.

load("@rules_java//java:defs.bzl", "java_library")

java_library(
    name = "replication-api",
    srcs = glob(["src/main/java/com/googlesource/gerrit/plugins/replication/api/*.java"]),
    visibility = ["//visibility:public"],
    deps = ["@external_plugin_deps//:com_google_gerrit_gerrit_plugin_api"],
)
