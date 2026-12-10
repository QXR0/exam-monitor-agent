package com.xq.exam_monitor_agent.tool;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public final class BrowserPageTool {
    private BrowserPageTool() {}

    public enum Format { HTML }

    /** 保存渲染后的 DOM、原始入口和框架位置，供后续试采重新找到同一来源。 */
    public record PageData(URI entryUrl, URI url, List<Integer> framePath, String body) {
        /** 输入框架路径时复制保存，避免后续遍历修改快照。 */
        public PageData {
            framePath = List.copyOf(framePath);
        }

        /** 无参数，返回本工具采集的来源格式。 */
        public Format format() {
            return Format.HTML;
        }

        /** 输入已打开的入口页，沿快照的框架路径定位，网址变化时返回 null。 */
        Frame findFrame(Page page) {
            Frame frame = page.mainFrame();
            for (int index : framePath) {
                List<Frame> children = frame.childFrames();
                if (index < 0 || index >= children.size()) {
                    return null;
                }
                frame = children.get(index);
            }
            return !frame.isDetached() && url.toString().equals(frame.url()) ? frame : null;
        }
    }

    /** 输入栏目入口，返回主页和 HTTP(S) 内嵌页面的渲染 DOM。 */
    public static List<PageData> capture(URI url) {
        return withPage(url, page -> snapshot(url, page));
    }

    /** 输入入口与采集操作，在已加载的浏览器页面执行并返回结果，结束后关闭浏览器。 */
    static <T> T withPage(URI entry, Function<Page, T> operation) {
        if (!RecipeValidationTool.isHttpUrl(entry)) {
            throw new IllegalArgumentException("请输入完整的 HTTP(S) 栏目网址");
        }
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chromium"));
             BrowserContext context = browser.newContext(new Browser.NewContextOptions().setAcceptDownloads(false))) {
            Page page = context.newPage();
            navigate(page, entry);
            return operation.apply(page);
        }
    }

    /** 输入活动页面与栏目入口，等待 DOM 加载；持续联网的页面使用等待结束时的内容。 */
    static void navigate(Page page, URI entry) {
        Response response = page.navigate(entry.toString(), new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(25_000));
        if (response == null || !response.ok()) {
            throw new IllegalStateException("入口网址加载失败：" + (response == null ? entry : response.status() + " " + response.url()));
        }
        try {
            page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(7_000));
        } catch (TimeoutError busyPage) {
            // 持续轮询的页面也可能已经渲染好公告。
        }
    }

    /** 输入入口和活动页面，返回各 HTML 框架的位置、网址和 DOM。 */
    static List<PageData> snapshot(URI entry, Page page) {
        List<PageData> pages = new ArrayList<>();
        for (Frame frame : page.frames()) {
            String address = frame.url();
            if (frame.isDetached() || !(address.startsWith("http://") || address.startsWith("https://"))) {
                continue;
            }
            Object type = frame.evaluate("document.contentType");
            if (!"text/html".equals(type) && !"application/xhtml+xml".equals(type)) {
                continue;
            }
            List<Integer> path = new ArrayList<>();
            for (Frame child = frame; child.parentFrame() != null; child = child.parentFrame()) {
                path.addFirst(child.parentFrame().childFrames().indexOf(child));
            }
            pages.add(new PageData(entry, URI.create(address), path, frame.content()));
        }
        return List.copyOf(pages);
    }
}
