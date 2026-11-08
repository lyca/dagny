package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Attribute Value Template (AVT) evaluator extracted from {@link AstInstructionEvaluator}.
 */
final class AstAvtEvaluator {

    private AstAvtEvaluator() {}

    public static String evaluateAvt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }
        if (avtPattern.startsWith("{@") && avtPattern.endsWith("}") && avtPattern.indexOf('{', 1) == -1 && !avtPattern.contains("$")) {
            String attrName = avtPattern.substring(2, avtPattern.length() - 1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return store.getRawValue(a).toString();
                }
            }
            return "";
        }
        return evaluateAvt(store, contextNode, AttributeValueTemplate.parse(avtPattern));
    }

    public static String evaluateAvt(NodeStore store, int contextNode, AttributeValueTemplate avt) {
        if (avt == null || avt.parts().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null) {
                    continue;
                }
                Controller ctrl = Controller.current();
                int curPos = ctrl != null ? ctrl.currentPosition() : 0;
                int curSz = ctrl != null ? ctrl.currentSize() : 0;
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, store, contextNode, curPos > 0 ? curPos : 1, curSz > 0 ? curSz : 1, Collections.emptyMap());
                Sequence res = XPathEvaluator.eval(exp.ast(), ctx);
                if (!res.isEmpty()) {
                    List<Item> merged = new ArrayList<>(res.size());
                    StringBuilder pendingText = null;
                    var rawIt = res.iterate();
                    while (rawIt.hasNext()) {
                        Item itm = rawIt.next();
                        if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                            String s = xn.stringValue();
                            if (s != null && !s.isEmpty()) {
                                if (pendingText == null) pendingText = new StringBuilder(s);
                                else pendingText.append(s);
                            }
                        } else {
                            if (pendingText != null) {
                                merged.add(StringValue.of(pendingText.toString()));
                                pendingText = null;
                            }
                            merged.add(itm);
                        }
                    }
                    if (pendingText != null) {
                        merged.add(StringValue.of(pendingText.toString()));
                    }
                    res = Sequence.of(merged.toArray(Item[]::new));
                }
                res = XdmCoercion.atomize(res);
                if (ctrl != null && ctrl.isBackwardsCompatible()) {
                    if (!res.isEmpty()) {
                        sb.append(res.head().stringValue());
                    }
                } else {
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                }
            }
        }
        return sb.toString();
    }

    public static String evaluateAvtObject(NodeStore store, int contextNode, Object avt) {
        if (avt instanceof AttributeValueTemplate avtObj) {
            return evaluateAvt(store, contextNode, avtObj);
        } else if (avt instanceof String s) {
            return evaluateAvt(store, contextNode, s);
        }
        return avt != null ? avt.toString() : "";
    }

    public static String evaluateAvtItem(Item item, Object avt) {
        return evaluateAvtItem(Controller.current(), item, avt);
    }

    public static String evaluateAvtItem(Controller controller, Item item, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (item instanceof NodeItem ni) {
            return evaluateAvtObject(ni.nodeStore(), ni.nodeId(), avt);
        }
        if (item instanceof StreamedNodeItem sni && avt instanceof String s) {
            if (s.startsWith("{@") && s.endsWith("}")) {
                String attrName = s.substring(2, s.length() - 1);
                String val = sni.getAttributeValue(attrName);
                return val != null ? val : "";
            }
        }
        AttributeValueTemplate avtObj = (avt instanceof AttributeValueTemplate a) ? a : AttributeValueTemplate.parse(avt.toString());
        if (avtObj == null || avtObj.parts().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (var part : avtObj.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null) {
                    continue;
                }
                Controller ctrl = controller != null ? controller : Controller.current();
                int curPos = ctrl != null ? ctrl.currentPosition() : 0;
                int curSz = ctrl != null ? ctrl.currentSize() : 0;
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, item, curPos > 0 ? curPos : 1, curSz > 0 ? curSz : 1, Collections.emptyMap());
                Sequence res = XPathEvaluator.eval(exp.ast(), ctx);
                if (!res.isEmpty()) {
                    List<Item> merged = new ArrayList<>(res.size());
                    StringBuilder pendingText = null;
                    var rawIt = res.iterate();
                    while (rawIt.hasNext()) {
                        Item itm = rawIt.next();
                        if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                            String s = xn.stringValue();
                            if (s != null && !s.isEmpty()) {
                                if (pendingText == null) pendingText = new StringBuilder(s);
                                else pendingText.append(s);
                            }
                        } else {
                            if (pendingText != null) {
                                merged.add(StringValue.of(pendingText.toString()));
                                pendingText = null;
                            }
                            merged.add(itm);
                        }
                    }
                    if (pendingText != null) {
                        merged.add(StringValue.of(pendingText.toString()));
                    }
                    res = Sequence.of(merged.toArray(Item[]::new));
                }
                res = XdmCoercion.atomize(res);
                if (ctrl != null && ctrl.isBackwardsCompatible()) {
                    if (!res.isEmpty()) {
                        sb.append(res.head().stringValue());
                    }
                } else {
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                }
            }
        }
        return sb.toString();
    }

    public static String evalAvtOpt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null) return null;
        return evaluateAvt(store, contextNode, avtPattern);
    }
}
