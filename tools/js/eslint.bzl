"""Standalone stand-in for Gerrit's //tools/js:eslint.bzl.

The plugin UI is linted against Gerrit's shared ESLint configuration, which is
only available in the Gerrit source tree. When the plugin is built in the
Gerrit source tree, //tools/js:eslint.bzl resolves to Gerrit's own file and
this one is not used.
"""

def plugin_eslint():
    """Lints the plugin UI. A no-op when building standalone."""
    pass
