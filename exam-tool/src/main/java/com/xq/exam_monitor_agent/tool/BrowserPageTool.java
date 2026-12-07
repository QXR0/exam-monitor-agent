package com.xq.exam_monitor_agent.tool;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitUntilState;

public final class BrowserPageTool {
    private BrowserPageTool() {}

    public enum Format { HTML, JSON }

    /** url 标识正文来源，baseUrl 用来补全公告链接。接口的 baseUrl 取发起请求的页面地址。 */
    public record PageData(URI url, URI baseUrl, Format format, String body) {}

    private record ApiResponse(Response response, URI baseUrl) {}

    /** 输入 HTTP(S) 入口网址，返回本次导航取得的页面、子页面和接口 JSON。 */
    public static List<PageData> capture(URI url) {
        if (!RecipeValidationTool.isHttpUrl(url)) {
            throw new IllegalArgumentException("请输入完整的 HTTP(S) 栏目网址");
        }
        BrowserType.LaunchOptions launchOptions = new BrowserType.LaunchOptions().setChannel("chromium");
        Browser.NewContextOptions contextOptions = new Browser.NewContextOptions().setAcceptDownloads(false);
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch(launchOptions);
             BrowserContext context = browser.newContext(contextOptions)) {
            Page page = context.newPage();
            Map<Frame, Response> documents = new HashMap<>();
            // 直接打开 JSON 网址时，它是 document，不会触发 XHR。
            page.onResponse(response -> {
                if ("document".equals(response.request().resourceType())) {
                    documents.put(response.frame(), response);
                }
            });
            Map<Request, URI> requestingPages = new HashMap<>();
            List<ApiResponse> apiResponses = new ArrayList<>();
            page.onRequest(request -> {
                String type = request.resourceType();
                if ("xhr".equals(type) || "fetch".equals(type)) {
                    // 框架稍后可能跳转，在请求发出时记住页面地址，用它补全这批公告的相对链接。
                    String address = request.frame().url();
                    if (address.startsWith("http://") || address.startsWith("https://")) {
                        requestingPages.put(request, URI.create(address));
                    }
                }
            });
            page.onRequestFinished(request -> {
                URI baseUrl = requestingPages.remove(request);
                if (baseUrl != null) {
                    Response response = request.response();
                    if (response != null && response.ok()) {
                        apiResponses.add(new ApiResponse(response, baseUrl));
                    }
                }
            });
            Page.NavigateOptions navigation = new Page.NavigateOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                    .setTimeout(25_000);
            Response main = page.navigate(url.toString(), navigation);
            if (main == null || !main.ok()) {
                throw new IllegalStateException("入口网址加载失败：" + (main == null ? url : main.status() + " " + main.url()));
            }
            try {
                page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(7_000));
            } catch (TimeoutError busyPage) {
                // 持续轮询的页面也能读取：等候结束后使用已经加载的内容。
            }

            List<PageData> results = readDocuments(page, documents);
            // 读取正文期间仍可能收到新的响应，遍历快照可以避免列表在中途变化。
            results.addAll(readJsonResponses(List.copyOf(apiResponses)));
            return List.copyOf(results);
        }
    }

    /** 输入已加载的页面及其导航响应，返回每个网页框架的 JSON 原文或渲染后的 HTML。 */
    private static List<PageData> readDocuments(Page page, Map<Frame, Response> documents) {
        List<PageData> results = new ArrayList<>();
        for (Frame frame : page.frames()) {
            if (frame.isDetached()) {
                continue;
            }
            String address = frame.url();
            if (!address.startsWith("http://") && !address.startsWith("https://")) {
                continue;
            }
            URI url = URI.create(address);
            Response response = documents.get(frame);
            if (response != null && !response.ok()) {
                continue;
            }
            String json = response == null ? null : readJsonBody(response);
            if (json != null) {
                results.add(new PageData(url, url, Format.JSON, json));
            } else {
                // DOM 包含脚本后来插入的公告，中文也已经由浏览器按网页编码解码。
                results.add(new PageData(url, url, Format.HTML, frame.content()));
            }
        }
        return results;
    }

    /** 输入本次导航完成的接口响应，返回带接口地址和所属页面地址的 JSON。 */
    private static List<PageData> readJsonResponses(List<ApiResponse> responses) {
        List<PageData> results = new ArrayList<>();
        for (ApiResponse api : responses) {
            Response response = api.response();
            String json = readJsonBody(response);
            if (json != null) {
                if (!response.url().startsWith("http://") && !response.url().startsWith("https://")) {
                    continue;
                }
                URI url = URI.create(response.url());
                results.add(new PageData(url, api.baseUrl(), Format.JSON, json));
            }
        }
        return results;
    }

    /** 输入浏览器响应，返回 JSON 原文。普通网页、二进制内容和已释放的正文返回 null。 */
    private static String readJsonBody(Response response) {
        String type = response.headers().getOrDefault("content-type", "").toLowerCase(Locale.ROOT);
        if (!type.contains("json") && !type.startsWith("text/") && !type.isEmpty()) {
            return null;
        }
        try {
            String body = response.text();
            if (body.startsWith("\uFEFF")) {
                body = body.substring(1); // 部分接口会在 JSON 前加一个字节顺序标记。
            }
            String start = body.stripLeading();
            if (type.contains("json") || start.startsWith("{") || start.startsWith("[")) {
                return body;
            }
        } catch (PlaywrightException unavailableBody) {
            // 页面跳转后，浏览器可能已经释放响应正文。
        }
        return null;
    }
}
