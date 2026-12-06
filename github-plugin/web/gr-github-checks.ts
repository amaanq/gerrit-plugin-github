/**
 * @license
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import {
  Category,
  ChangeData,
  CheckRun,
  ChecksProvider,
  FetchResponse,
  LinkIcon,
  ResponseCode,
  RunStatus,
} from '@gerritcodereview/typescript-api/checks';
import {PluginApi} from '@gerritcodereview/typescript-api/plugin';

/** A check run of a patch set on GitHub, as listed by the plugin's ci-runs endpoint. */
interface CiRunInfo {
  name: string;
  status: string;
  conclusion?: string;
  url?: string;
  started_at?: string;
  completed_at?: string;
  label?: string;
}

const STATUSES: Record<string, RunStatus> = {
  queued: RunStatus.SCHEDULED,
  waiting: RunStatus.SCHEDULED,
  requested: RunStatus.SCHEDULED,
  pending: RunStatus.SCHEDULED,
  in_progress: RunStatus.RUNNING,
  completed: RunStatus.COMPLETED,
};

const CATEGORIES: Record<string, Category> = {
  success: Category.SUCCESS,
  neutral: Category.INFO,
  skipped: Category.INFO,
  cancelled: Category.WARNING,
  stale: Category.WARNING,
};

/** Shows the GitHub Actions check runs of patch sets on the Checks tab. */
export class GitHubChecksProvider implements ChecksProvider {
  constructor(private readonly plugin: PluginApi) {}

  async fetch(change: ChangeData): Promise<FetchResponse> {
    const path =
      `/changes/${encodeURIComponent(change.repo)}~${change.changeNumber}` +
      `/revisions/${change.patchsetNumber}` +
      `/${encodeURIComponent(this.plugin.getPluginName())}~ci-runs`;
    let runs: CiRunInfo[];
    try {
      runs = (await this.plugin.restApi().get<CiRunInfo[]>(path)) ?? [];
    } catch (e) {
      return {responseCode: ResponseCode.ERROR, errorMessage: String(e)};
    }
    return {
      responseCode: ResponseCode.OK,
      runs: runs.map(run => this.toCheckRun(change, run)),
    };
  }

  private toCheckRun(change: ChangeData, run: CiRunInfo): CheckRun {
    const completed = run.status === 'completed';
    return {
      change: change.changeNumber,
      patchset: change.patchsetNumber,
      checkName: run.name,
      labelName: run.label,
      status: STATUSES[run.status] ?? RunStatus.RUNNABLE,
      statusLink: run.url,
      startedTimestamp: run.started_at ? new Date(run.started_at) : undefined,
      finishedTimestamp: run.completed_at ? new Date(run.completed_at) : undefined,
      results: completed
        ? [
            {
              category: CATEGORIES[run.conclusion ?? ''] ?? Category.ERROR,
              summary: run.conclusion ?? 'completed',
              links: run.url
                ? [{url: run.url, primary: true, icon: LinkIcon.EXTERNAL}]
                : [],
            },
          ]
        : [],
    };
  }
}
