// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathAstCache;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.io.InputStream;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;

/**
 * Slim facade coordinating the XSLT parsing pipeline.
 */
public final class XsltLoader {
    private final PackageRegistry packageRegistry;
    private final PackageLinker packageLinker;
    private final InstructionBuilder instructionBuilder;
    private final OutputInstructionBuilder outputInstructionBuilder;
    private final ModelBuilder modelBuilder;
    private final StaticChecker staticChecker;
    private final NamePool namePool;
    private volatile URIResolver uriResolver;
    private volatile Map<String, Sequence> staticParameters = new HashMap<>();

    public XsltLoader() {
        this(new PackageRegistry(), null, NamePool.getDefault());
    }

    public XsltLoader(NamePool namePool) {
        this(new PackageRegistry(), null, namePool);
    }

    public XsltLoader(PackageRegistry packageRegistry) {
        this(packageRegistry, null, NamePool.getDefault());
    }

    public XsltLoader(PackageRegistry packageRegistry, URIResolver uriResolver) {
        this(packageRegistry, uriResolver, NamePool.getDefault());
    }

    public XsltLoader(PackageRegistry packageRegistry, URIResolver uriResolver, NamePool namePool) {
        this.packageRegistry = packageRegistry != null ? packageRegistry : new PackageRegistry();
        this.uriResolver = uriResolver;
        this.namePool = namePool != null ? namePool : NamePool.getDefault();
        this.packageLinker = new PackageLinker(this.packageRegistry, uriResolver);
        this.packageLinker.setLoader(this);
        this.instructionBuilder = new InstructionBuilder();
        this.outputInstructionBuilder = this.instructionBuilder.getOutputBuilder();
        this.modelBuilder = new ModelBuilder(this.instructionBuilder);
        this.staticChecker = new StaticChecker();
    }

    public NamePool getNamePool() {
        return this.namePool;
    }

    public void setURIResolver(URIResolver uriResolver) {
        this.uriResolver = uriResolver;
    }

    public URIResolver getURIResolver() {
        return this.uriResolver;
    }

    public void setStaticParameters(Map<String, Sequence> staticParameters) {
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : new HashMap<>();
    }

    public void registerPackage(String uri, String version, Object source, String systemId) {
        this.packageLinker.registerPackage(uri, version, source, systemId);
    }

    public PackageRegistry getPackageRegistry() {
        return this.packageRegistry;
    }

    public Stylesheet load(Reader reader) throws Exception {
        return load(new InputSource(reader), null);
    }

    public Stylesheet load(Reader reader, String systemId) throws Exception {
        InputSource is = new InputSource(reader);
        is.setSystemId(systemId);
        return load(is, systemId);
    }

    public Stylesheet load(InputStream inputStream) throws Exception {
        return load(new InputSource(inputStream), null);
    }

    public Stylesheet load(InputStream inputStream, String systemId) throws Exception {
        InputSource is = new InputSource(inputStream);
        is.setSystemId(systemId);
        return load(is, systemId);
    }

    public Stylesheet load(InputSource source) throws Exception {
        return load(source, source.getSystemId());
    }

    public Stylesheet load(InputSource source, String systemId) throws Exception {
        CompileOptions options = CompileOptions.builder()
                .staticParameters(this.staticParameters)
                .uriResolver(this.uriResolver)
                .build();
        return load(source, systemId, options, false, this.namePool);
    }

    public Stylesheet load(InputSource source, String systemId, CompileOptions options) throws Exception {
        return load(source, systemId, options, false, this.namePool);
    }

    public Stylesheet load(
            InputSource source,
            String systemId,
            CompileOptions options,
            boolean isSecondaryPackage,
            NamePool compilationNamePool) throws Exception {
        CompileOptions effOptions = options != null ? options : CompileOptions.DEFAULT;
        NamePool effectivePool = compilationNamePool != null ? compilationNamePool : this.namePool;
        ModuleReader moduleReader = new ModuleReader(effOptions.uriResolver(), effOptions.staticParameters(), effectivePool, effOptions.securityPolicy());
        PrecedenceResolver precedenceResolver = new PrecedenceResolver(
                moduleReader,
                this.modelBuilder,
                this.packageLinker,
                this.staticChecker,
                effOptions,
                isSecondaryPackage
        );
        if (!PackageRegistry.CURRENT.isBound()) {
            if (!XPathAstCache.CURRENT.isBound()) {
                return ScopedValue.where(PackageRegistry.CURRENT, this.packageRegistry.snapshot())
                        .where(XPathAstCache.CURRENT, new XPathAstCache())
                        .call(() -> precedenceResolver.resolve(source, systemId));
            }
            return ScopedValue.where(PackageRegistry.CURRENT, this.packageRegistry.snapshot())
                    .call(() -> precedenceResolver.resolve(source, systemId));
        }
        if (!XPathAstCache.CURRENT.isBound()) {
            return ScopedValue.where(XPathAstCache.CURRENT, new XPathAstCache())
                    .call(() -> precedenceResolver.resolve(source, systemId));
        }
        return precedenceResolver.resolve(source, systemId);
    }
}
