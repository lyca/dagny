package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.TemplateRule;

record PrioritizedRule(TemplateRule rule, int originalIndex, int declarationOrder) {}
