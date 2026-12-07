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
uploader and the change owner are trusted, such patch sets are not pushed; the
GitHub App instead comments asking maintainers to review and vote `Verified+1`
manually.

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
: File or directory path that requires both the uploader and change owner to be
trusted before pushing to CI.  Changes are diffed against the merge base with
the target branch (so parent commits in a chain and old paths of renames are
included).  May be specified multiple times.\
Default: .github
