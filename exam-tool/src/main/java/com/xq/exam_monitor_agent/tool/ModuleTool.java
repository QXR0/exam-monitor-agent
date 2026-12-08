package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.Format;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** 从已保存的正文中识别下级栏目入口，供 Agent 决定下一次导航。 */
public final class ModuleTool {
    private static final String NAVIGATION =
            "nav, [role=navigation], [role=menu], .nav, .menu, .modules, .module-list, .channel-list, h1, h2, h3, h4";
    private static final Pattern MORE = Pattern.compile("(更多|查看更多|更多公告|更多信息|进入栏目|more)[\\s.>»›…]*",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> COLUMN_NAMES = Set.of(
            "通知公告", "招考公告", "考试公告", "报名公告", "面试公告", "招考信息", "面试安排", "考试动态", "公示公告");
    private static final Pattern LIST_PATH = Pattern.compile(
            ".*/(?:(?:col(?:umn)?|channel|categor(?:y|ies)|modules?)/[^/.]+|(?:list|index|column|channel)(?:[_-]?\\d+)?(?:\\.[a-z0-9]+)?)/?",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> MENU_FIELDS = Set.of(
            "module", "modules", "column", "columns", "channel", "channels", "category", "categories",
            "menu", "menus", "navigation", "children");

    public record ModuleLink(String label, String url, String evidence, boolean visited) {}
    public record Inspection(boolean hasModuleLinks, List<ModuleLink> links) {}

    /** 输入本次采集的来源编号，检查完整正文，返回是否发现模块入口、入口地址、判断依据和访问状态。 */
    @Tool(name = "inspectModules", description = "检查来源是否含下级模块，返回候选栏目链接、判断依据和本次是否已访问")
    public Inspection inspectModules(@ToolParam(name = "sourceId", description = "captureSources 返回的来源编号") String sourceId,
                                     RuntimeContext context) {
        PageData page = NoticeSourceTool.requireSource(sourceId, context);
        Map<String, ModuleLink> links = new LinkedHashMap<>();
        if (page.format() == Format.HTML) {
            for (Element anchor : Jsoup.parse(page.body(), page.url().toString()).select("a[href]")) {
                String href = anchor.attr("href").strip();
                if (href.isEmpty() || isPageAnchor(href) || anchor.hasAttr("download")) {
                    continue;
                }
                String label = anchor.text();
                if (label.isBlank()) {
                    label = anchor.hasAttr("aria-label") ? anchor.attr("aria-label") : anchor.attr("title");
                }
                String evidence = anchor.closest(NAVIGATION) == null ? "" : "链接位于导航、菜单或标题内";
                // absUrl 会按 HTML 的 base 标签补全链接。
                addCandidate(page.url(), anchor.absUrl("href"), label, evidence, context, links);
            }
        } else {
            inspectJson(JsonNoticeTool.readDocument(page), "", page.baseUrl(), context, links);
        }
        return new Inspection(!links.isEmpty(), List.copyOf(links.values()));
    }

    /** 输入 JSON 节点、所属字段和发起请求的页面地址，把含栏目证据的名称及网址加入结果。 */
    private static void inspectJson(JsonNode node, String field, URI base, RuntimeContext context,
                                    Map<String, ModuleLink> links) {
        if (node == null || !node.isContainerNode()) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                inspectJson(item, field, base, context, links);
            }
            return;
        }
        String href = firstText(node, "columnUrl", "channelUrl", "moduleUrl", "url", "href", "link", "path");
        if (!href.isEmpty()) {
            String label = firstText(node, "columnName", "channelName", "moduleName", "name", "title", "label", "text");
            String evidence = "";
            if (MENU_FIELDS.contains(field.toLowerCase(Locale.ROOT))) {
                evidence = "链接来自 JSON 字段 " + field;
            } else if (node.has("columnUrl") || node.has("channelUrl") || node.has("moduleUrl")
                    || MENU_FIELDS.contains(node.path("type").asText().toLowerCase(Locale.ROOT))) {
                evidence = "对象含栏目地址或栏目类型";
            }
            addCandidate(base, href, label, evidence, context, links);
        }
        node.fields().forEachRemaining(child -> inspectJson(child.getValue(), child.getKey(), base, context, links));
    }

    /** 输入 JSON 对象及按优先级排列的字段名，返回第一个非空文本；找不到时返回空字符串。 */
    private static String firstText(JsonNode node, String... names) {
        for (String name : names) {
            String value = node.path(name).textValue();
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return "";
    }

    /** 输入原始链接、名称及结构依据，补全网址、判断是否像栏目，并按网址保存第一次识别的结果。 */
    private static void addCandidate(URI base, String href, String label, String evidence, RuntimeContext context,
                                     Map<String, ModuleLink> links) {
        String url = navigationUrl(base, href);
        if (url.isEmpty() || links.containsKey(url)) {
            return;
        }
        if (evidence.isEmpty()) {
            if (MORE.matcher(label).matches() || COLUMN_NAMES.contains(label)) {
                evidence = "链接文字为栏目名称或查看更多";
            } else if (LIST_PATH.matcher(URI.create(url).getPath()).matches()) {
                evidence = "网址含栏目或列表路径";
            } else {
                return;
            }
        }
        boolean visited = Boolean.TRUE.equals(context.get(url, Boolean.class));
        links.put(url, new ModuleLink(label, url, evidence, visited));
    }

    /** 输入基址和链接，返回用于打开与去重的 HTTP(S) 地址。保留查询串和前端路由，略去普通页内定位。 */
    static String navigationUrl(URI base, String href) {
        if (isPageAnchor(href)) {
            return "";
        }
        if (href.startsWith("#")) {
            // 将 #/ 和 #!/ 路由接在当前页面后，再按与普通链接相同的规则处理。
            href = base.toString().split("#", 2)[0] + href;
        }
        String url = NoticeRows.resolveLink(base, href);
        int hash = url.indexOf('#');
        return hash >= 0 && isPageAnchor(url.substring(hash)) ? url.substring(0, hash) : url;
    }

    /** 输入原始链接或片段，返回它是否仅用于页内定位。 */
    private static boolean isPageAnchor(String href) {
        return href.startsWith("#") && !href.startsWith("#/") && !href.startsWith("#!/");
    }
}
