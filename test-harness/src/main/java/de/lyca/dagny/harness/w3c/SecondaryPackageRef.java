// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.io.File;

/**
 * Reference to a secondary package defined in a test catalog environment or test-case.
 */
public record SecondaryPackageRef(String uri, String packageVersion, File file, String content, String systemId) {}
