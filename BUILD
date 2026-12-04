# Path prefix of this plugin's packages: "plugins/github/" when built in the
# Gerrit source tree, empty when built standalone.
PLUGIN_PREFIX = package_name() + "/" if package_name() else ""

# Formatters, only available in the standalone build: @format is a dev
# dependency, see MODULE.bazel.
STANDALONE_FORMAT_TARGETS = [
    "format",
    "format.check",
] if not package_name() else []

[
    alias(
        name = name,
        actual = "@format//:" + name,
    )
    for name in STANDALONE_FORMAT_TARGETS
]

genrule(
    name = "github",
    srcs = [
        ":github-plugin",
        ":github-oauth",
    ],
    outs = ["github.zip"],
    cmd = "zip -o $@ $(SRCS)",
)

genrule(
    name = "github-oauth",
    srcs = ["//%sgithub-oauth:github-oauth_deploy.jar" % PLUGIN_PREFIX],
    outs = ["github-oauth.jar"],
    cmd = "cp $< $@",
)

genrule(
    name = "github-plugin",
    srcs = ["//%sgithub-plugin" % PLUGIN_PREFIX],
    outs = ["github-plugin.jar"],
    cmd = "cp $< $@",
)
