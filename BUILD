# Path prefix of this plugin's packages: "plugins/github/" when built in the
# Gerrit source tree, empty when built standalone.
PLUGIN_PREFIX = package_name() + "/" if package_name() else ""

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
