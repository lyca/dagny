package de.lyca.dagny.compiler.xslt.loader;

public record AcceptDeclaration(String component, String names, String visibility) {
    public boolean matches(String compType, String qname, int arity) {
        if (!"*".equals(this.component) && !this.component.equals(compType)) {
            return false;
        }
        return matchesName(this.names, qname, arity);
    }

    public double getPriority(String compType, String targetQName, int arity) {
        if (!matches(compType, targetQName, arity)) {
            return Double.NEGATIVE_INFINITY;
        }
        double maxP = Double.NEGATIVE_INFINITY;
        String[] tokens = this.names.split("\\s+");
        for (String tok : tokens) {
            if (matchesSingle(tok, targetQName, arity)) {
                maxP = Math.max(maxP, getTokenPriority(tok));
            }
        }
        return maxP;
    }

    private static double getTokenPriority(String tok) {
        if ("*".equals(tok)) return -0.5;
        if (tok.startsWith("Q{") && tok.endsWith("}*")) return -0.25;
        if (tok.endsWith(":*")) return -0.25;
        if (tok.startsWith("*:")) return -0.25;
        return 0.5;
    }

    private static boolean matchesName(String patternList, String targetQName, int arity) {
        String[] patterns = patternList.split("\\s+");
        for (String pat : patterns) {
            if (matchesSingle(pat, targetQName, arity)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesSingle(String pat, String targetQName, int arity) {
        if (pat.contains("#")) {
            String[] parts = pat.split("#");
            String namePat = parts[0];
            int expectedArity = Integer.parseInt(parts[1]);
            if (arity >= 0 && arity != expectedArity) {
                return false;
            }
            return matchQName(namePat, targetQName);
        }
        return matchQName(pat, targetQName);
    }

    private static boolean matchQName(String pat, String target) {
        if ("*".equals(pat)) return true;
        if (pat.startsWith("Q{") && pat.endsWith("}*")) {
            String targetUri = target.startsWith("Q{") && target.contains("}")
                    ? target.substring(2, target.indexOf('}')) : "";
            String patUri = pat.substring(2, pat.length() - 2);
            return patUri.equals(targetUri);
        }
        if (pat.endsWith(":*")) {
            String prefix = pat.substring(0, pat.length() - 2);
            return target.startsWith(prefix + ":");
        }
        if (pat.startsWith("*:")) {
            String local = pat.substring(2);
            String targetLocal = target.contains(":") ? target.substring(target.lastIndexOf(':') + 1)
                    : (target.contains("}") ? target.substring(target.lastIndexOf('}') + 1) : target);
            return local.equals(targetLocal);
        }
        return pat.equals(target);
    }
}
