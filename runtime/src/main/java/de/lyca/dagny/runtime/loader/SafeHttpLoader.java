// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLConnection;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Hardened HTTP/HTTPS resource loader enforcing connect/read timeouts, bounded redirects,
 * and {@link XmlSecurityPolicy} protocol checks on the initial URI and every redirect hop.
 */
public final class SafeHttpLoader {

    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 3_000;
    public static final int DEFAULT_READ_TIMEOUT_MS = 5_000;
    public static final int MAX_REDIRECTS = 5;

    public record HttpResponse(byte[] bytes, String contentType) {}

    private SafeHttpLoader() {}

    public static InputStream openStream(URI uri, XmlSecurityPolicy policy) throws IOException {
        XmlSecurityPolicy effective = Objects.requireNonNullElse(policy, XmlSecurityPolicy.DEFAULT);
        return openStream(uri, effective, effective::allowsExternalResource);
    }

    public static InputStream openStream(URI uri, XmlSecurityPolicy policy, Predicate<String> protocolValidator) throws IOException {
        HttpURLConnection conn = openConnected(uri, policy, protocolValidator);
        try {
            InputStream raw = conn.getInputStream();
            return new FilterInputStream(raw) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        conn.disconnect();
                    }
                }
            };
        } catch (IOException e) {
            conn.disconnect();
            throw e;
        } catch (RuntimeException e) {
            conn.disconnect();
            throw e;
        }
    }

    public static HttpResponse readAllBytes(URI uri, XmlSecurityPolicy policy) throws IOException {
        XmlSecurityPolicy effective = Objects.requireNonNullElse(policy, XmlSecurityPolicy.DEFAULT);
        return readAllBytes(uri, effective, effective::allowsExternalResource);
    }

    public static HttpResponse readAllBytes(URI uri, XmlSecurityPolicy policy, Predicate<String> protocolValidator) throws IOException {
        HttpURLConnection conn = openConnected(uri, policy, protocolValidator);
        try (InputStream in = conn.getInputStream()) {
            return new HttpResponse(in.readAllBytes(), conn.getContentType());
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openConnected(URI startUri, XmlSecurityPolicy policy, Predicate<String> protocolValidator) throws IOException {
        Objects.requireNonNull(startUri, "uri must not be null");
        XmlSecurityPolicy effective = Objects.requireNonNullElse(policy, XmlSecurityPolicy.DEFAULT);
        Predicate<String> validator = protocolValidator != null ? protocolValidator : effective::allowsExternalResource;

        URI current = startUri;
        for (int attempt = 0; attempt <= MAX_REDIRECTS; attempt++) {
            validateHttpScheme(current, validator);
            URLConnection urlConn = current.toURL().openConnection();
            if (!(urlConn instanceof HttpURLConnection conn)) {
                throw new IOException("Expected HttpURLConnection for URI: " + current);
            }
            conn.setConnectTimeout(DEFAULT_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(DEFAULT_READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            boolean keepOpen = false;
            try {
                int status = conn.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        throw new IOException("HTTP redirect without Location header: " + current);
                    }
                    if (attempt == MAX_REDIRECTS) {
                        throw new IOException("Too many HTTP redirects reading resource: " + startUri);
                    }
                    current = current.resolve(location.trim());
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException("HTTP " + status + " reading resource: " + current);
                }
                keepOpen = true;
                return conn;
            } finally {
                if (!keepOpen) {
                    conn.disconnect();
                }
            }
        }
        throw new IOException("Too many HTTP redirects reading resource: " + startUri);
    }

    private static void validateHttpScheme(URI uri, Predicate<String> protocolValidator) throws IOException {
        String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new IOException("Unsupported HTTP scheme: " + uri);
        }
        if (!protocolValidator.test(scheme)) {
            throw new IOException("External access with protocol '" + scheme + "' is disallowed by XmlSecurityPolicy: " + uri);
        }
    }
}
