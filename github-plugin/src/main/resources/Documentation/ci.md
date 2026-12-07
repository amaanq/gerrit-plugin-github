GitHub Actions
==============

Projects can run GitHub Actions on Gerrit changes using a GitHub repository
(referred to here as the CI repository).  Patch sets are pushed to branches
named `review/<change>/<patch set>`, triggering workflows on push.  When the
configured `ciCheck` completes, the GitHub App votes its conclusion on the
configured label (`Verified` by default).

Only the current patch set of an open change receives a vote; results for
earlier patch sets are posted as comments without voting.  Once a result is
posted, a newer patch set is uploaded, or the change is merged or abandoned,
the branch is deleted.  Re-running the check on GitHub will post a new vote.

Triggering runs
---------------

Because workflows triggered on branch pushes have access to the CI repository's
runners, caches, and secrets, patch sets are only pushed once vouched for by a
member of the trusted group:

* Patch sets uploaded by members of `ciTrustedGroup` are pushed automatically.
* Patch sets uploaded by anyone else are pushed when a member of
  `ciTrustedGroup` votes the trigger vote (`Code-Review+1` by default).

Patch sets touching a protected path (`.github` by default) could modify
workflows to bypass checks or abuse the CI repository's token.  Unless both the
uploader and the change owner are trusted, such patch sets are only pushed once
a maintainer reviews them and votes on the configured protected label (see
[Protected label](#protected-label)).  If no protected label is configured, the
GitHub App instead asks maintainers to review and vote `Verified+1` manually,
skipping GitHub Actions altogether.

Only open changes targeting `refs/heads/` are pushed (so `refs/meta/config`
changes stay on Gerrit).  Private and work-in-progress changes are also skipped
since the CI repository may be public; their current patch set is pushed once
they become public and ready for review.

Permissions
-----------

The GitHub App needs these permissions on the CI repository:

* Checks (Read-only), subscribed to the *Check run* event, to receive check
  results.
* Contents (Read and write), to push and delete patch set branches.
* Workflows (Read and write), to push patch sets that modify workflows.

The GitHub App's Gerrit account (`github-app` by default) needs permission to
vote on the configured label.

Settings
--------

Configure CI in the `plugin "github-plugin"` section of `project.config`
(inherited from parent projects as usual):

```
  [plugin "github-plugin"]
    ciRepository = example/project-ci
    ciCheck = Required Checks
    ciTrustedGroup = group CI Trusted
    ciTriggerLabel = Code-Review
    ciTriggerVote = 1
    ciProtectedPaths = .github
    ciProtectedLabel = CI-Review
    ciProtectedVote = 1
```

plugin.github-plugin.ciRepository
: The CI repository, as `owner/name`.  This can be the same repository that the
project replicates to, provided `mirror` is disabled on the replication remote
(otherwise replication will delete the `review/` branches).  Because workflows
triggered on branch pushes have access to repository tokens and secrets (unlike
pull requests from forks), keep workflows that run on patch sets to read-only
permissions and avoid exposing secrets.  Required.

plugin.github-plugin.ciCheck
: The check run name to vote on.  An aggregator job that depends on all other
required jobs works well here.  Required.

plugin.github-plugin.ciLabel
: The label to vote on: +1 on success, -1 on failure or timeout, and no vote
when cancelled or skipped.\
Default: Verified

plugin.github-plugin.ciTrustedGroup
: Gerrit group whose members' patch sets are pushed automatically on upload,
and whose trigger votes push untrusted patch sets.  If unset, nothing is
pushed.

plugin.github-plugin.ciTriggerLabel
: Label that a trusted member votes on to trigger CI for an untrusted patch
set.\
Default: Code-Review

plugin.github-plugin.ciTriggerVote
: Minimum vote on `ciTriggerLabel` that triggers a push.  Keeping or raising an
existing approval above this threshold does not re-trigger CI.\
Default: 1

plugin.github-plugin.ciProtectedPaths
: File or directory path that requires either trusted uploader and owner, or a
protected label vote, before pushing to CI.  Changes are diffed against the
merge base with the target branch (so parent commits in a chain and old paths
of renames are included).  May be specified multiple times.\
Default: .github

plugin.github-plugin.ciProtectedLabel
: Optional label that maintainers vote on after reviewing protected path
changes to allow CI to run.  Anyone permitted to vote on this label can trigger
workflows with access to the CI repository's token and secrets, so configure it
as shown in [Protected label](#protected-label).  If unset, maintainers vote
manually instead.

plugin.github-plugin.ciProtectedVote
: Minimum vote on `ciProtectedLabel` that triggers a push.\
Default: 1

Protected label
---------------

Maintainers vote on the protected label after reviewing changes to protected
paths so GitHub Actions can still run on them.  The plugin pushes a patch set
when a vote crosses `ciProtectedVote`, or on upload if the vote was copied from
the previous patch set.  The plugin does not check who voted; access control is
handled by Gerrit's label permissions.

Configure the protected label so that:

* Only maintainers (such as `Project Owners`) can vote on it.
* Votes only copy across trivial rebases, so further workflow edits require a
  new review.
* It is a submit requirement for changes touching a protected path unless both
  the owner and uploader are trusted.  Otherwise, a change could still be
  submitted with a manual `Verified` vote without a workflow review.

For the default protected path (`.github`) and a trusted group named
`CI Trusted`, add the following to `project.config`:

```
  [label "CI-Review"]
    function = NoBlock
    value = 0 Not reviewed
    value = +1 Workflow changes reviewed
    defaultValue = 0
    copyCondition = changekind:TRIVIAL_REBASE
  [submit-requirement "CI-Review"]
    description = Changes to workflows have to be reviewed by a project owner.
    applicableIf = file:\"^\\\\.github/.*\" AND NOT (ownerin:\"CI Trusted\" AND uploaderin:\"CI Trusted\")
    submittableIf = label:CI-Review=MAX
    canOverrideInChildProjects = false
  [access "refs/heads/*"]
    label-CI-Review = +0..+1 group Project Owners
  [plugin "github-plugin"]
    ciProtectedLabel = CI-Review
```

`function = NoBlock` is required because the submit requirement enforces the
label instead.  Add one `file:` term per protected path in `applicableIf`,
double-escaping backslashes (once for the git config syntax, once for the query
regex).  If editing `project.config` outside the web UI, make sure `groups`
lists both `CI Trusted` and `Project Owners` (`global:Project-Owners`).
