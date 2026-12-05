# DISCLAIMER

This plugin is a fork of the
[original Gerrit GitHub plugin](https://gerrit.googlesource.com/plugins/github),
which is under the Apache 2 license and is currently deprecated, to make it work
with the latest versions of Gerrit.

**This plugin is maintained for personal use, on a best-effort basis, with no
guarantees of correctness or support.  New features are currently not accepted.**

For an officially-supported plugin, please instead look at the
[GerritForge GitHub plugin](https://github.com/GerritForge/github) instead.

Gerrit GitHub plugin
=============
This plugin allows existing GitHub repositories to be integrated
as Gerrit projects.

Why using GitHub and Gerrit together ?
--------------------------------------

Many people see Gerrit and GitHub as opposites: the pull-request
model adopted by GitHub is often used as "easy shortcut" to the
more comprehensive and structured code-review process in Gerrit.

There are many discussion threads on this:
- http://programmers.stackexchange.com/questions/173262/gerrit-code-review-or-githubs-fork-and-pull-model
- http://stackoverflow.com/questions/2451644/gerrit-with-github
- http://julien.danjou.info/blog/2013/rant-about-github-pull-request-workflow-implementation

In reality there are already OpenSource projects that have started
using the two tools together:
- OpenStack (https://wiki.openstack.org/wiki/GerritJenkinsGithub)
- MediaWiki (http://www.mediawiki.org/wiki/Gerrit)

The reason for using GitHub and Gerrit together are:
a) GitHub is widely recognised and accessible by lots of world-wide sites.
b) Using a public GitHub repo allows to "off-load" a lot of git pull traffic.
c) Pull-request allows novice users to start getting involved.
d) Gerrit code-review define the quality gates for avoiding "noise" of
   unstructured contributions.

Why a Gerrit plugin ?
---------------------

When using GitHub and Gerrit together, the "master of truth" has to be
Gerrit: this is because it is the place where more control in terms of
security and workflow can be defined.

A Gerrit plugin can help controlling the GitHub replica and importing
the pull requests as Gerrit changes.


Integration points
------------------

### Authentication. (DONE - Change-Id: I7291a90014e51316af3cb07fd03785c1ef33acd0)

Users can login to Gerrit using the same username and credentials
in GitHub. Gerrit login points to GitHub for generating the OAuth token
to be used for the code-review authenticated session.

The initial Gerrit registration page can be customised to import
GitHub SSH Keys directly into Gerrit.

### Push-Pull replication. (DONE - Change-Id: I596b2e80b4d9519668a1ab289d6c950139d6a922)

Existing GitHub repositories are automatically replicated to Gerrit
for the purpose of performing code-review and pushing back changes
once approved. Additionally to the standard Gerrit push replication,
supports as well the ability to pull branches from remote GitHub
repositories.

### Pull-request to Change. (DONE - Change-Id: d669e351a03798cc2ec966d028458f083c232564)

Hooks into the GitHub pull-request mechanism to automatically create
a Change in Gerrit submitted for review.

Each pull request is squashed into a single change on its target branch,
based on the commit the pull request branches off from.  Like a squash merge
on GitHub, the commit message lists the messages of the commits of the pull
request below its title and description, and credits their authors.  The
Change-Id of the change is derived from the pull request, so that pushing to
the pull request again adds a new patch set to the same change.

Pull requests stacked on top of each other, for example with `gh stack`, are
imported as a relation chain on the branch the bottom pull request targets.

The plugin keeps pull requests in sync with their changes as its GitHub App,
through the installation of the App on the owner of the repository.  When a
pull request is first imported, a comment on the pull request links to its
change.  When the change is merged, the pull request is closed with a comment
linking to the merged commit, as GitHub cannot tell that the squashed commit
merged the pull request.  Likewise, abandoning or restoring the change closes
or reopens the pull request.

Draft pull requests are imported as work-in-progress changes, and converting
a pull request to a draft or marking it as ready for review does the same to
its change.  Closing a pull request abandons its change, reopening it restores
the change, and editing its title or description updates the commit message of
the change.

This plugin also automatically synchronizes comments between GitHub and Gerrit:

* Direct GitHub PR comments without any review are converted to Gerrit replies
  without any reviews.
* GitHub PR reviews are converted to Gerrit replies, and any reviews made are
  attached.  Because of the way we convert pull requests into Gerrit changes,
  comments made on individual Github commits and/or lines not in Gerrit's current
  rebase can end up existing, so we move those to file-level and attach the
  relevant diff.  Likewise, Gerrit allows users to comment on commit messages,
  and those are posted as part of the main comment.
* GitHub PR approval/change requests are turned into Code-Review votes.  The
  plugin will look up the permissions of the user giving the vote, and give the
  magnitudally highest vote in each direction (so e.g. a random user's approval
  is CR+1, but a project owner's approval on GitHub is CR+2).
* Because comment thread (un)resolution on Gerrit requires a comment to be
  posted, and GitHub doesn't, we create synthetic comments when the user
  resolves a review thread without posting any comment.
* Gerrit doesn't allow editing published comments, but it does allow replacing
  their text, which is what deleting them does.  When a comment is edited or
  deleted on GitHub, the plugin replaces its text on Gerrit the same way, with
  the new text marked *(edited on GitHub)*, or with *(deleted on GitHub)*.  The
  rest of the reply, such as votes, is kept.  Edits and deletions on Gerrit are
  not synchronized to GitHub.

Comments are posted on GitHub as the GitHub App, mentioning the GitHub user of
their author.  If the user doesn't have a Gerrit account, the plugin will create
one, and if the user later signs into Gerrit they will adopt their comments
automatically.

How to build this plugin
------------------------

The plugin is built with [Bazel](https://bazel.build/), preferably through
[Bazelisk](https://github.com/bazelbuild/bazelisk).  Both the legacy in-tree
build method and the
[Bazel module-based standalone build](https://ostrovsky.org/gerrit/bzlmod/bzlmod_presentation.html#/)
are supported.

In either case, the resulting `github-oauth.jar` library must be copied to
`$GERRIT_SITE/lib`, and the `github-plugin.jar` plugin must be copied to
`$GERRIT_SITE/plugins`.

### Standalone build

The standalone build is supported for both Gerrit 3.14 and 3.15.  Gerrit 3.14.6
has been tested to work.

```
  git clone https://gerrit.googlesource.com/plugins/github
  cd github
  bazelisk build //:github
```

`bazel-bin/github.zip` then contains both `github-oauth.jar` and
`github-plugin.jar`, which are also available as
`bazel-bin/github-oauth.jar` and `bazel-bin/github-plugin.jar`.

To run the tests:

```
  bazelisk test //...
```

To format the Java and Bazel files:

```
  bazelisk run //:format
  bazelisk run //:format.check
```

The standalone build compiles and tests the plugin against the Gerrit
version set by `GERRIT_API_VERSION` in `MODULE.bazel`.  To build against
another Gerrit release, e.g. Gerrit 3.14, change it and update the Bazel
lock file:

```
  sed -i 's/^GERRIT_API_VERSION = .*/GERRIT_API_VERSION = "3.14.6"/' MODULE.bazel
  bazelisk test --lockfile_mode=update //...
```

### Build in the Gerrit source tree

This method is only supported with Gerrit 3.15.

Clone or link the plugin into the `plugins` directory of the Gerrit source
tree, and link its module fragment into Gerrit's `plugins` directory,
replacing the placeholder file provided by Gerrit. When linking a checkout
that was also built standalone, remove its `bazel-*` convenience symlinks
first, as Bazel would otherwise try to load packages through them.

```
  git clone --recurse-submodules https://gerrit.googlesource.com/gerrit
  git clone https://gerrit.googlesource.com/plugins/github
  cd gerrit/plugins
  ln -s ../../github .
  rm external_plugin_deps.MODULE.bazel
  ln -s github/external_plugin_deps.MODULE.bazel .
  cd ..
```

Then build the plugin and run its tests from the Gerrit source tree:

```
  bazelisk build --lockfile_mode=update plugins/github
  bazelisk test --lockfile_mode=update plugins/github/...
```

The plugin UI can be checked against Gerrit's ESLint configuration with:

```
  bazelisk test --lockfile_mode=update plugins/github/github-plugin/web:lint_test
```

The artifacts are created in `bazel-bin/plugins/github`.

### singleusergroup plugin

You need to install the singleusergroup plugin for Gerrit
(see https://gerrit-review.googlesource.com/#/admin/projects/plugins/singleusergroup).

This plugin is needed to allow Gerrit to use individual users as Groups for being
used in Gerrit ACLs. As of Gerrit 3.3 singleuserplugin is a core plugin and
included in Gerrit tree (if it was cloned recursively).

Example:
  cd gerrit
  bazelisk build plugins/singleusergroup
  cp bazel-bin/plugins/singleusergroup/singleusergroup.jar $GERRIT_SITE/plugins/.

### Register Gerrit as GitHub Apps

The plugin acts on GitHub as a GitHub App, and users sign in to Gerrit with a
second GitHub App, which can only read their email addresses.  Users thus never
authorize Gerrit to act on their behalf, as signing in through an App gives it
all of the permissions of the App for the user.

Register both Apps on https://github.com/settings/apps/new, or on the settings
of the organization that is to own them.

The App that Gerrit acts as, with:

* GitHub App name: Gerrit
* Homepage URL: https://review.my-domain.org
* Webhook URL: https://review.my-domain.org/plugins/github-plugin/webhook
* Webhook secret: a random secret
* Repository permissions: Contents, Pull requests and Workflows (Read and
  write), and Issues (Read-only)
* Organization permissions: Members (Read-only)
* Subscribe to events: Pull request, Issue comment, Pull request review, Pull
  request review comment and Pull request review thread

Then generate a private key for the App, copy it to
`$GERRIT_SITE/data/github-plugin/app.pem`, readable only by Gerrit, and install
the App on the repositories to import.

The App that users sign in with, with:

* GitHub App name: Gerrit sign-in
* Homepage URL: https://review.my-domain.org
* Callback URL: https://review.my-domain.org/oauth
* Expire user authorization tokens: checked
* Webhook: inactive
* Account permissions: Email addresses (Read-only), and no other permissions

Then generate a client secret for the App, which needs no installation.

Users import the repositories that the App is installed on from the
"Repositories" page of the "GitHub" menu, which is only offered to users who
have the `Create Project` capability in Gerrit.

### Running Gerrit init to configure the GitHub Apps

* java -jar bazel-bin/gerrit.war init -d `$GERRIT_SITE`
* User Authentication
* Authentication method []: HTTP
* Get username from custom HTTP header [Y/n]? Y
* Username HTTP header []: GITHUB_USER
* SSO logout URL : /oauth/reset

* GitHub Integration

* GitHub URL: [https://github.com]: <confirm>
* GitHub API URL: [https://api.github.com]: <confirm>
* GitHub App ID []: <App ID of the App that Gerrit acts as>
* GitHub App Webhook Secret: <webhook secret of that App>
* GitHub App private key file [data/github-plugin/app.pem]: <confirm>
* Sign-in GitHub App Client ID []: <Client ID of the App that users sign in with>
* Sign-in GitHub App Client Secret: <client secret of that App>
* Gerrit account of the GitHub App [github-app]: <confirm>
* Gerrit OAuth implementation [http/?]: <http or oauth>

Init also enables `gerrit.autoReload` in `etc/replication.config`, so that the
replication plugin picks up the replication remotes that the plugin sets up for
imported repositories without being reloaded.

### Receiving Pull Request events to automatically import

Pull requests are imported as they are opened and updated through the webhook
of the GitHub App, which is sent by GitHub for every installation of the App.
Webhook events are verified with the webhook secret of the App, and rejected
when it is not set.

Pull requests are imported as the Gerrit account `github-app`, which the plugin
creates as a service user when it starts.  Another account can be configured as
`appAccount` in the `github` section of `etc/gerrit.config`.

### GitHub groups

The plugin provides the groups `github/<organization>` and
`github/<organization>/<team>`, whose members are the users who belong to the
organization or team on GitHub, as seen by the GitHub App.  These groups only
cover the organizations that the App is installed on, provided it has the
"Members" organization permission, and only users who signed in with GitHub.

### Notes

#### Enforcing Size Quota

When a repository is imported from GitHub, the plugin verifies that its size does not exceed any
configured quota constraints.

A common case is a quota defined by the
[quota plugin](https://gerrit.googlesource.com/plugins/quota/+/refs/heads/master/src/main/resources/Documentation/config.md#quota),
which can restrict how much storage space repositories may consume or how many repositories can be
created within a given namespace.

If an imported repository exceeds the allowed quota, the operation fails with an error message.
For example:

```text
Unable to create repository foo/bar: project cannot be created because a quota for the namespace
'foo/*' allows at most 3 projects and 3 projects already exist.
```
