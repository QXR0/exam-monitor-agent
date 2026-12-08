package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/** 供已有 Java 调用方按预设配方批量采集。NoticeAgent 使用可逐步检查和修订配方的工具。 */
public final class NoticeTool {
    private static final System.Logger LOG = System.getLogger(NoticeTool.class.getName());
    private final List<NoticeRecipe> recipes;

    /** 输入本次采集的配方，按栏目保存第一份有效配方。全部无效时抛出异常。 */
    public NoticeTool(List<NoticeRecipe> recipes) {
        if (recipes == null || recipes.isEmpty()) {
            throw new IllegalArgumentException("至少需要一份栏目配方");
        }
        Set<String> modules = new HashSet<>();
        List<NoticeRecipe> validRecipes = new ArrayList<>();
        for (NoticeRecipe recipe : recipes) {
            try {
                RecipeValidationTool.validate(recipe);
            } catch (IllegalArgumentException e) {
                String module = recipe == null ? null : recipe.module();
                LOG.log(System.Logger.Level.WARNING, "跳过栏目 {0} 的无效配方：{1}", module, e.getMessage());
                continue;
            }
            if (!modules.add(recipe.module())) {
                LOG.log(System.Logger.Level.WARNING, "跳过栏目 {0} 的重复配方", recipe.module());
                continue;
            }
            validRecipes.add(recipe);
        }
        if (validRecipes.isEmpty()) {
            throw new IllegalArgumentException("没有可用的栏目配方");
        }
        this.recipes = List.copyOf(validRecipes);
    }

    /** 输入入口网址，只打开一次浏览器，返回各栏目在各份响应中匹配到的公告。 */
    @Tool(name = "collectNotices", description = "从考试栏目网址采集公告，按已配置的栏目和来源返回标题、详情链接及日期")
    public List<NoticeResult> collectNotices(@ToolParam(name = "url", description = "完整的 HTTP(S) 栏目网址") String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("请提供考试栏目的入口网址");
        }
        List<PageData> pages = BrowserPageTool.capture(URI.create(url));
        List<NoticeResult> results = new ArrayList<>();
        for (PageData page : pages) {
            Document html = null;
            JsonNode json = null;
            if (page.format() == BrowserPageTool.Format.HTML) {
                html = Jsoup.parse(page.body(), page.url().toString());
            } else {
                try {
                    json = JsonNoticeTool.readDocument(page);
                } catch (IllegalArgumentException invalidJson) {
                    // 页面还可能请求其他服务，损坏的接口正文不妨碍读取同页其他栏目。
                    continue;
                }
            }
            for (NoticeRecipe recipe : recipes) {
                if (!RecipeValidationTool.matches(recipe, page.url(), html, json)) {
                    continue;
                }
                NoticeResult result;
                if (html != null) {
                    result = HtmlNoticeTool.parse(recipe, html, page.url());
                } else {
                    result = JsonNoticeTool.parse(recipe, json, page.url(), page.baseUrl());
                }
                // 同名数组或相似标签也可能是菜单，至少读出一条标题和详情链接才归入栏目。
                if (result.validCount() > 0) {
                    results.add(result);
                }
            }
        }
        return List.copyOf(results);
    }
}
