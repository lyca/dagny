<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Security Policy

## Supported Versions

Security fixes are provided for the latest minor release line targeting **Java 25 LTS**:

| Version | Java Requirement | Supported |
| :--- | :--- | :---: |
| `1.0.x` | Java 25 LTS | :white_check_mark: |
| `0.1.x` | Java 25 LTS | :x: |

## Reporting a Vulnerability

Please **do not** open public GitHub issues for suspected security vulnerabilities.

Instead, report vulnerabilities confidentially via **GitHub Private Vulnerability Reporting**:

- Open a private security advisory at: <https://github.com/lyca/dagny/security/advisories/new>
- Alternatively, contact the maintainer directly via the GitHub profile at <https://github.com/lyca>.

When submitting a report, please include:

1. Affected module(s) and version (e.g., `de.lyca.dagny:compiler:1.0.0`, `de.lyca.dagny:runtime:1.0.0`).
2. Minimal reproduction steps (XSLT stylesheet, XPath expression, XML input, and `TransformerFactory` / `XmlSecurityPolicy` configuration).
3. Impact assessment (e.g., XXE, SSRF, DoS / resource exhaustion, sandbox escape) and any suggested mitigation.

### Response Expectations

- **Acknowledgement:** Within 3 business days.
- **Triage & Assessment:** Within 7 business days, including severity classification and target fix timeline.
- **Coordinated Disclosure:** A fix and security advisory will be published before public disclosure of exploit details.

## Built-In Security Model

Dagný is designed for **Security-by-Design** when processing untrusted XML inputs and stylesheets:

- **Immutable [`XmlSecurityPolicy`](runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java):**
  - `XmlSecurityPolicy.DEFAULT` and `XmlSecurityPolicy.STRICT_SECURE` enforce entity-expansion limits (Billion Laughs protection), external DTD/XXE blocking, and protocol restrictions uniformly across XML ingestion, stylesheet loading, `fn:doc`, `fn:unparsed-text`, `fn:json-doc`, and streaming cursors.
- **Standard JAXP Hardening:**
  - Full support for `XMLConstants.FEATURE_SECURE_PROCESSING`, `XMLConstants.ACCESS_EXTERNAL_DTD`, `XMLConstants.ACCESS_EXTERNAL_STYLESHEET`, and Dagný's `access-external-resources` attribute on `DagnyTransformerFactory`.
  - Enabling `FEATURE_SECURE_PROCESSING` activates `STRICT_SECURE` limits and disables external protocol access by default.
- **SSRF & Network Hardening ([`SafeHttpLoader`](runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java)):**
  - Enforces bounded connect/read timeouts, a maximum of 5 redirects, and per-hop protocol validation to prevent redirect-based protocol smuggling.
- **Stack & Resource Exhaustion Protection:**
  - Tree traversals (including `DOMSource`/`DOMResult` via `DagnyDomBridge`) operate iteratively to prevent stack-overflow DoS on deeply nested inputs.
  - Static runtime caches (`WoodstoxFactoryCache`, `XPathRegexCache`, `CollationRegistry`) have strict upper bounds, and off-heap FFM `Arena` instances are deterministically released via `TransformResourceTracker`.

### Recommended Configuration for Untrusted Inputs

```java
TransformerFactory factory = TransformerFactory.newInstance();
factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true);
factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
```
