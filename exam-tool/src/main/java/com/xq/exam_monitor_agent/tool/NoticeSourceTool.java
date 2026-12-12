package com.xq.exam_monitor_agent.tool;

import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.Format;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** 打开栏目时给 Agent 看预览，试采时用对应的完整原文。 */
public final class NoticeSourceTool {
    private static final int PREVIEW_LIMIT = 4096;
    private final List<NoticeRecipe> configuredRecipes;
    private final NoticePreview noticePreview;

    /** 一份渲染页面。Agent 看 preview 选来源，用 sourceId 试采。 */
    public record Source(String sourceId, URI url, Format format, String preview) {}

    /** 打开一次栏目得到的来源列表，以及调用方预先提供的配方。 */
    public record Capture(List<Source> sources, List<NoticeRecipe> configuredRecipes) {}

    /** 输入候选配方，创建供独立试采使用的工具。 */
    public NoticeSourceTool(List<NoticeRecipe> configuredRecipes) {
        this(configuredRecipes, null);
    }

    /** 输入候选配方和可选的前端试采记录，创建本次 Agent 使用的工具。 */
    public NoticeSourceTool(List<NoticeRecipe> configuredRecipes, NoticePreview noticePreview) {
        List<NoticeRecipe> recipes = new ArrayList<>();
        // 跳过空条目，保留可以向 Agent 展示的候选配方。
        for (NoticeRecipe noticeRecipe : configuredRecipes) {
            if (noticeRecipe != null) {
                recipes.add(noticeRecipe);
            }
        }
        this.configuredRecipes = List.copyOf(recipes);
        this.noticePreview = noticePreview;
    }

    /** 输入入口或下级模块网址，返回本次导航的来源预览和候选配方，记录已访问页面供后续遍历。 */
    @Tool(name = "captureSources", description = "打开栏目，返回每份来源的编号、网址、格式、正文预览及已有配方")
    public Capture captureSources(@ToolParam(name = "url", description = "完整的 HTTP(S) 栏目网址") String url,
                                  RuntimeContext context) {
        List<Source> sources = new ArrayList<>();
        URI entry = URI.create(url);
        if (noticePreview != null && !noticePreview.GetEntryUrl().getHost().equalsIgnoreCase(entry.getHost())) {
            throw new IllegalArgumentException("请使用当前入口网站的栏目地址");
        }
        List<PageData> pageDatas = BrowserPageTool.Capture(entry, noticePreview != null);
        context.put(ModuleTool.navigationUrl(entry, url), Boolean.class, true);
        // 将实际读取的各个页面保留在本次会话中，试采按来源编号取回完整 DOM。
        for (PageData pageData : pageDatas) {
            context.put(ModuleTool.navigationUrl(pageData.url(), pageData.url().toString()), Boolean.class, true);
            String sourceId = UUID.randomUUID().toString();
            context.put(sourceId, PageData.class, pageData);
            sources.add(new Source(sourceId, pageData.url(), pageData.format(), preview(pageData)));
        }
        return new Capture(List.copyOf(sources), configuredRecipes);
    }

    /** 输入来源编号与一份配方 JSON，在该来源的完整正文上提取公告并返回行级诊断，包括零命中的结果。 */
    @Tool(name = "extractNotices", description = "在选定 DOM 上执行配方，按栏目返回公告、行级诊断及实际点击的 onclick 与详情网址")
    public List<NoticeResult> extractNotices(@ToolParam(name = "sourceId", description = "已查看的来源编号") String sourceId,
                                             @ToolParam(name = "recipeJson", description = "通过校验的完整栏目配方 JSON 字符串") String recipeJson,
                                             RuntimeContext context) {
        PageData page = requireSource(sourceId, context);
        NoticeRecipe recipe = RecipeValidationTool.readRecipe(recipeJson);
        if (recipe.sourceUrl() != null && !recipe.sourceUrl().equals(page.url())) {
            throw new IllegalArgumentException("配方 sourceUrl 为 " + recipe.sourceUrl() + "，所选来源为 " + page.url());
        }
        List<NoticeResult> noticeResults = HtmlNoticeTool.Extract(recipe, page, noticePreview != null);
        if (noticePreview != null) {
            noticePreview.Record(page.entryUrl(), recipe, noticeResults);
        }
        return noticeResults;
    }

    /** 输入来源编号和本次运行的上下文，返回保存的完整响应；编号无效时提示重新选择来源。 */
    static PageData requireSource(String sourceId, RuntimeContext context) {
        PageData page = context.get(sourceId, PageData.class);
        if (page == null) {
            throw new IllegalArgumentException("请使用本次 captureSources 返回的来源编号");
        }
        return page;
    }

    /** 输入完整响应，返回正文开头供 Agent 找字段。HTML 预览只取 body，略去脚本和样式。 */
    private static String preview(PageData page) {
        Element body = Jsoup.parse(page.body()).body();
        body.select("script, style").remove();
        String text = body.outerHtml();
        if (text.length() > PREVIEW_LIMIT) {
            return text.substring(0, PREVIEW_LIMIT) + "…（预览已截断）";
        }
        return text;
    }
}
