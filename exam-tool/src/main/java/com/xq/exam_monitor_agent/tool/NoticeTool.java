package com.xq.exam_monitor_agent.tool;

import com.microsoft.playwright.Page;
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
import java.util.function.Function;

/** 供已有 Java 调用方按预设配方批量采集。NoticeAgent 使用可逐步检查和修订配方的工具。 */
public final class NoticeTool {
    private static final System.Logger LOG = System.getLogger(NoticeTool.class.getName());
    private final List<NoticeRecipe> noticeRecipes;

    /** 输入本次采集的配方，按栏目保存第一份有效配方。全部无效时抛出异常。 */
    public NoticeTool(List<NoticeRecipe> noticeRecipes) {
        if (noticeRecipes == null || noticeRecipes.isEmpty()) {
            throw new IllegalArgumentException("至少需要一份栏目配方");
        }
        Set<NoticeRecipe> seen = new HashSet<>();
        Set<String> fixedModules = new HashSet<>();
        List<NoticeRecipe> validRecipes = new ArrayList<>();
        for (NoticeRecipe noticeRecipe : noticeRecipes) {
            try {
                RecipeValidationTool.validate(noticeRecipe);
            } catch (IllegalArgumentException e) {
                String module = noticeRecipe == null ? null : noticeRecipe.module();
                LOG.log(System.Logger.Level.WARNING, "跳过栏目 {0} 的无效配方：{1}", module, e.getMessage());
                continue;
            }
            if (!seen.add(noticeRecipe) || noticeRecipe.module() != null && !fixedModules.add(noticeRecipe.module())) {
                LOG.log(System.Logger.Level.WARNING, "跳过栏目 {0} 的重复配方", noticeRecipe.module());
                continue;
            }
            validRecipes.add(noticeRecipe);
        }
        if (validRecipes.isEmpty()) {
            throw new IllegalArgumentException("没有可用的栏目配方");
        }
        this.noticeRecipes = List.copyOf(validRecipes);
    }

    /** 输入入口网址，按各份 DOM 和栏目规则采集，返回有有效公告的栏目。 */
    @Tool(name = "collectNotices", description = "从考试栏目网址采集公告，按已配置的栏目和来源返回标题、详情链接及日期")
    public List<NoticeResult> collectNotices(@ToolParam(name = "url", description = "完整的 HTTP(S) 栏目网址") String url) {
        return CollectNotices(url, false);
    }

    /** 输入完整入口和是否限制为公网，返回按配方提取到有效公告的栏目。 */
    public List<NoticeResult> CollectNotices(String url, boolean publicOnly) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("请提供考试栏目的入口网址");
        }
        URI uri = URI.create(url);
        return BrowserPageTool.WithPage(uri, publicOnly, new Function<Page, List<NoticeResult>>() {
            /** 输入浏览器已打开的页面，返回各个栏目的提取结果。 */
            @Override
            public List<NoticeResult> apply(Page page) {
                return collectFromPage(uri, page);
            }
        });
    }

    /** 输入入口与活动页面，在同一浏览器中按快照匹配各栏目配方，返回成功采集的结果。 */
    private List<NoticeResult> collectFromPage(URI url, Page page) {
        List<PageData>pageDatas = BrowserPageTool.snapshot(page, url);
        List<NoticeResult> noticeResult = new ArrayList<>();
        for (PageData pageData : pageDatas) {
            for (NoticeRecipe recipe : noticeRecipes) {
                if (recipe.sourceUrl() != null && !recipe.sourceUrl().equals(pageData.url())) {
                    continue;
                }
                for (NoticeResult result : HtmlNoticeTool.Extract(recipe, pageData, page)) {
                    if (result.validCount() > 0) {
                        noticeResult.add(result);
                    }
                }
            }
        }
        return List.copyOf(noticeResult);
    }
}
