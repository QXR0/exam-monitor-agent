package com.xq.exam_monitor_agent.tool;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitUntilState;
import com.xq.exam_monitor_agent.tool.CheckPageTool.PageData;

public final class BrowserPageTool {
    private BrowserPageTool() {}

    /** 让页面自己发出 XHR/fetch，同时保留渲染后的文档供 HTML 解析。 */
    public static List<PageData> capture(URI url) {
        var options = new BrowserType.LaunchOptions().setHeadless(true);
        String channel = System.getenv("EXAM_BROWSER_CHANNEL");
        if (channel == null && Files.isRegularFile(Path.of("C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"))) {
            channel = "msedge";
        }
        var driver = new Playwright.CreateOptions();
        if (channel != null && !channel.isBlank()) {
            options.setChannel(channel);
            driver.setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"));
        }
        try (Playwright playwright = Playwright.create(driver);
             Browser browser = playwright.chromium().launch(options);
             BrowserContext context = browser.newContext(new Browser.NewContextOptions().setAcceptDownloads(false))) {
            Page page = context.newPage();
            List<Response> responses = new ArrayList<>();
            page.onRequestFinished(request -> {
                if ("xhr".equals(request.resourceType()) || "fetch".equals(request.resourceType())) {
                    Response response = request.response();
                    if (response != null && response.ok()) responses.add(response);
                }
            });
            page.navigate(url.toString(), new Page.NavigateOptions().setTimeout(25000).setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
            try {
                page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(7000));
            } catch (TimeoutError busyPage) {
                // 有些网页持续轮询。此时使用已经加载的内容。
            }
            List<PageData> sources = new ArrayList<>();
            for (Frame frame : page.frames()) {
                if (!frame.isDetached() && (frame.url().startsWith("https://") || frame.url().startsWith("http://"))) {
                    sources.add(new PageData(URI.create(frame.url()), "text/html", frame.content()));
                }
            }
            for (Response response : List.copyOf(responses)) {
                String type = response.headers().getOrDefault("content-type", "");
                if (!type.contains("json") && !type.startsWith("text/") && !type.isEmpty()) continue;
                try {
                    PageData source = new PageData(URI.create(response.url()), URI.create(response.frame().url()),
                            type, response.text());
                    if (source.isJson()) sources.add(source);
                } catch (PlaywrightException unavailableBody) {
                    // 导航或缓存可能已释放某个请求的正文，仍可使用其他已捕获的响应。
                }
            }
            return sources;
        }
    }
}
