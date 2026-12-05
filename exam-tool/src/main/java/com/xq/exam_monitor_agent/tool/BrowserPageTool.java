package com.xq.exam_monitor_agent.tool;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitUntilState;
import com.xq.exam_monitor_agent.tool.CheckPageTool.PageData;

public final class BrowserPageTool {
    private BrowserPageTool() {}

    /** 用浏览器打开网址，依次返回渲染后的 HTML 和页面通过 XHR 或 fetch 加载的 JSON。 */
    public static List<PageData> capture(URI url) {
        BrowserType.LaunchOptions launchOptions = new BrowserType.LaunchOptions().setChannel("chromium");
        Browser.NewContextOptions contextOptions = new Browser.NewContextOptions().setAcceptDownloads(false);
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch(launchOptions);
             BrowserContext context = browser.newContext(contextOptions)) {
            Page page = context.newPage();
            List<Response> apiResponses = new ArrayList<>();
            listenForApiResponses(page, apiResponses);
            loadPage(page, url);

            List<PageData> results = readFrameHtml(page);
            // 读取正文期间仍可能收到新的响应，遍历快照可以避免列表在中途变化。
            results.addAll(readJsonResponses(List.copyOf(apiResponses)));
            return results;
        }
    }

    private static void listenForApiResponses(Page page, List<Response> responses) {
        page.onRequestFinished(request -> {
            String resourceType = request.resourceType();
            if ("xhr".equals(resourceType) || "fetch".equals(resourceType)) {
                Response response = request.response();
                if (response != null && response.ok()) {
                    responses.add(response);
                }
            }
        });
    }

    private static void loadPage(Page page, URI url) {
        Page.NavigateOptions navigation = new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                .setTimeout(25_000);
        page.navigate(url.toString(), navigation);
        try {
            page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(7_000));
        } catch (TimeoutError busyPage) {
            // 持续轮询的页面可能一直有请求，超时后使用已经加载的内容。
        }
    }

    private static List<PageData> readFrameHtml(Page page) {
        List<PageData> documents = new ArrayList<>();
        for (Frame frame : page.frames()) {
            if (frame.isDetached()) {
                continue;
            }
            String url = frame.url();
            if (url.startsWith("http://") || url.startsWith("https://")) {
                documents.add(new PageData(URI.create(url), "text/html", frame.content()));
            }
        }
        return documents;
    }

    private static List<PageData> readJsonResponses(List<Response> responses) {
        List<PageData> jsonResponses = new ArrayList<>();
        for (Response response : responses) {
            String contentType = response.headers().getOrDefault("content-type", "");
            // 有些接口用文本类型返回 JSON，也有接口省略 Content-Type。
            boolean mayBeJson = contentType.contains("json") || contentType.startsWith("text/") || contentType.isEmpty();
            if (!mayBeJson) {
                continue;
            }
            try {
                URI responseUrl = URI.create(response.url());
                URI frameUrl = URI.create(response.frame().url());
                PageData data = new PageData(responseUrl, frameUrl, contentType, response.text());
                if (data.isJson()) {
                    jsonResponses.add(data);
                }
            } catch (PlaywrightException unavailableBody) {
                // 页面跳转或缓存清理可能释放响应正文，继续处理下一条。
            }
        }
        return jsonResponses;
    }
}
