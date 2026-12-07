GitHub Actions
==============

Projects can run GitHub Actions on Gerrit changes using a GitHub repository
(referred to here as the CI repository).  Patch sets are pushed to branches
named `review/<change>/<patch set>`, triggering workflows on push.  When the
configured `ciCheck` completes, the GitHub App votes its conclusion on the
configured label (`Verified` by default).

Only the current patch set of an open change receives a vote; results for
earlier patch sets are posted as comments without voting.  Once a result is
posted, the branch is deleted.  Re-running the check on GitHub will post a new
vote.

The plugin does not push patch sets to the CI repository yet, so an external
service is still needed to push them.

Permissions
-----------

The GitHub App needs these permissions on the CI repository:

* Checks (Read-only), subscribed to the *Check run* event, to receive check
  results.
* Contents (Read and write), to delete patch set branches.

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
