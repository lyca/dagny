// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.TemplateRule;

record PrioritizedRule(TemplateRule rule, int originalIndex, int declarationOrder) {}
