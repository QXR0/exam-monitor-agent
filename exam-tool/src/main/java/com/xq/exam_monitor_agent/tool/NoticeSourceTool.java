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
import java.util.Objects;
import java.util.UUID;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** 打开栏目时给 Agent 看预览，试采时用对应的完整原文。 */
public final class NoticeSourceTool {
    private static final int PREVIEW_LIMIT = 4096;
    private final List<NoticeRecipe> configuredRecipes;

    /** 一份页面或接口响应。Agent 看 preview 选来源，用 sourceId 试采。 */
    public record Source(String sourceId, URI url, Format format, String preview) {}
    /** 打开一次栏目得到的来源列表，以及调用方预先提供的配方。 */
    public record Capture(List<Source> sources, List<NoticeRecipe> configuredRecipes) {}

    /** 输入候选配方，跳过空条目后保存副本供 Agent 查看。空列表表示需要根据原文编写配方。 */
    public NoticeSourceTool(List<NoticeRecipe> configuredRecipes) {
        this.configuredRecipes = configuredRecipes.stream().filter(Objects::nonNull).toList();
    }

    /** 输入入口或下级模块网址，返回本次导航的来源预览和候选配方，记录已访问页面供后续遍历。 */
    @Tool(name = "captureSources", description = "打开栏目，返回每份来源的编号、网址、格式、正文预览及已有配方")
    public Capture captureSources(@ToolParam(name = "url", description = "完整的 HTTP(S) 栏目网址") String url,
                                  RuntimeContext context) {
        List<Source> sources = new ArrayList<>();
        URI entry = URI.create(url);
        List<PageData> pages = BrowserPageTool.capture(entry);
        context.put(ModuleTool.navigationUrl(entry, url), Boolean.class, true);
        for (PageData page : pages) {
            // 框架和跳转后的页面也已读取；页面发起的接口请求不能算作访问了同名栏目。
            if (page.format() == Format.HTML || page.url().equals(page.baseUrl())) {
                context.put(ModuleTool.navigationUrl(page.url(), page.url().toString()), Boolean.class, true);
            }
            // 同一网址可能返回多份响应，每份单独编号。
            String sourceId = UUID.randomUUID().toString();
            context.put(sourceId, PageData.class, page);
            sources.add(new Source(sourceId, page.url(), page.format(), preview(page)));
        }
        return new Capture(List.copyOf(sources), configuredRecipes);
    }

    /** 输入来源编号与一份配方 JSON，在该来源的完整正文上提取公告并返回行级诊断，包括零命中的结果。 */
    @Tool(name = "extractNotices", description = "在选定来源上执行一份配方，返回公告、匹配行数、空标题数、无效链接数、重复行和日期问题")
    public NoticeResult extractNotices(@ToolParam(name = "sourceId", description = "已查看的来源编号") String sourceId,
                                       @ToolParam(name = "recipeJson", description = "通过校验的完整栏目配方 JSON 字符串") String recipeJson,
                                       RuntimeContext context) {
        PageData page = requireSource(sourceId, context);
        NoticeRecipe recipe = RecipeValidationTool.readRecipe(recipeJson);
        if (recipe.sourceUrl() != null && !recipe.sourceUrl().equals(page.url())) {
            throw new IllegalArgumentException("配方 sourceUrl 为 " + recipe.sourceUrl() + "，所选来源为 " + page.url());
        }
        Format recipeFormat = recipe.html() == null ? Format.JSON : Format.HTML;
        if (recipeFormat != page.format()) {
            throw new IllegalArgumentException("所选来源格式为 " + page.format() + "，请核对来源编号或配方类型");
        }
        if (recipeFormat == Format.HTML) {
            return HtmlNoticeTool.parse(recipe, Jsoup.parse(page.body(), page.url().toString()), page.url());
        }
        return JsonNoticeTool.parse(recipe, JsonNoticeTool.readDocument(page), page.url(), page.baseUrl());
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
        String text = page.body();
        if (page.format() == Format.HTML) {
            Element body = Jsoup.parse(text).body();
            body.select("script, style").remove();
            text = body.outerHtml();
        }
        if (text.length() > PREVIEW_LIMIT) {
            return text.substring(0, PREVIEW_LIMIT) + "…（预览已截断）";
        }
        return text;
    }
}
