load("@aspect_rules_ts//ts:defs.bzl", "ts_config", "ts_project")
load("@bazel_lib//lib:copy_to_bin.bzl", "copy_to_bin")
load("@com_googlesource_gerrit_bazlets//js:defs.bzl", "gerrit_js_bundle")
load("@github_plugin_npm//:defs.bzl", "npm_link_all_packages")
load("//tools/js:eslint.bzl", "plugin_eslint")

package(default_visibility = ["//visibility:public"])

npm_link_all_packages(name = "node_modules")

ts_config(
    name = "tsconfig",
    src = "tsconfig.json",
)

ts_project(
    name = "github-plugin-ts",
    srcs = glob(["**/*.ts"]),
    incremental = True,
    out_dir = "_bazel_ts_out",
    tsconfig = ":tsconfig",
    deps = [
        ":node_modules/@gerritcodereview/typescript-api",
        ":node_modules/lit",
    ],
)

copy_to_bin(
    name = "rollup.config",
    srcs = ["rollup.config.js"],
)

gerrit_js_bundle(
    name = "github-plugin",
    srcs = [":github-plugin-ts"],
    entry_point = "_bazel_ts_out/main.js",
    node_modules = ":node_modules",
    rollup_config = ":rollup.config",
)

# Run the lint tests with `bazel test plugins/github/github-plugin/web:lint_test`
# in the Gerrit source tree.
plugin_eslint()
