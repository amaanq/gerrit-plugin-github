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

// Rollup configuration used to bundle the plugin UI. The rollup plugins are
// resolved from this package's own node_modules, so that the bundle can be
// built both standalone and inside the Gerrit source tree.
const {nodeResolve} = require('@rollup/plugin-node-resolve');
const terser = require('@rollup/plugin-terser');

export default {
  treeshake: false,
  onwarn: warning => {
    // No warnings from rollup are allowed: most of them (e.g. unresolved
    // imports) are real errors in the bundle.
    throw new Error(warning.message);
  },
  // Context must be set to window to correctly process global variables.
  context: 'window',
  plugins: [
    nodeResolve(),
    terser({
      format: {
        comments: false,
      },
    }),
  ],
};
