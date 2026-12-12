package com.xq.exam_monitor_agent.tool;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.ServiceWorkerPolicy;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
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
    public static List<PageData> capture(URI uri) {
        return Capture(uri, false);
    }

    /** 输入入口和是否来自网页表单，返回浏览器渲染的主页及内嵌页面。 */
    static List<PageData> Capture(URI uri, boolean publicOnly) {
        return WithPage(uri, publicOnly, new Function<Page, List<PageData>>() {
            /** 输入已打开的页面，返回该入口所有 HTML 框架的快照。 */
            @Override
            public List<PageData> apply(Page page) {
                return snapshot(page, uri);
            }
        });
    }

    /** 输入网页提交的网址，返回它是否为可解析的公网 HTTP(S) 地址。 */
    public static boolean IsPublicUrl(URI uri) {
        if (!RecipeValidationTool.isHttpUrl(uri) || uri.getPort() > 65535 || uri.getPort() == 0) {
            return false;
        }
        try {
            // 域名可能同时有多个 IPv4 和 IPv6 地址，逐一排除本机和内网地址。
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                byte[] bytes = address.getAddress();
                if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                        || address.isLinkLocalAddress() || address.isMulticastAddress()) {
                    return false;
                }
                if (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc) {
                    return false;
                }
                if (bytes.length == 4 && (bytes[0] == 0 || bytes[0] == 100 && (bytes[1] & 0xc0) == 64)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException error) {
            return false;
        }
    }

    /** 输入活动页面与栏目入口，等待 DOM 加载；持续联网的页面使用等待结束时的内容。 */
    static void navigate(Page page, URI uri) {
        Response response = page.navigate(uri.toString(), new Page.NavigateOptions()
                .setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(25_000));
        if (response == null || !response.ok()) {
            throw new IllegalStateException("入口网址加载失败：" + (response == null ? uri : response.status() + " " + response.url()));
        }
        try {
            page.waitForLoadState(LoadState.NETWORKIDLE, new Page.WaitForLoadStateOptions().setTimeout(7_000));
        } catch (TimeoutError busyPage) {
            // 持续轮询的页面也可能已经渲染好公告。
        }
    }

    /** 输入入口、是否限制为公网和采集操作，返回本次采集结果，结束后关闭浏览器。 */
    static <T> T WithPage(URI uri, boolean publicOnly, Function<Page, T> operation) {
        if (!RecipeValidationTool.isHttpUrl(uri)) {
            throw new IllegalArgumentException("请输入完整的 HTTP(S) 栏目网址");
        }
        Browser.NewContextOptions options = new Browser.NewContextOptions().setAcceptDownloads(false);
        if (publicOnly) {
            options.setServiceWorkers(ServiceWorkerPolicy.BLOCK);
        }
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("chromium"));
             BrowserContext context = browser.newContext(options)) {
            if (publicOnly) {
                context.route("**/*", new Consumer<Route>() {
                    /** 输入浏览器请求，放行公网地址，拦截无效或内部地址，无返回值。 */
                    @Override
                    public void accept(Route route) {
                        try {
                            if (IsPublicUrl(URI.create(route.request().url()))) {
                                route.resume();
                                return;
                            }
                        } catch (IllegalArgumentException invalidUrl) {
                            // 网址不能解析时也阻止访问。
                        }
                        route.abort();
                    }
                });
            }
            Page page = context.newPage();
            navigate(page, uri);
            return operation.apply(page);
        }
    }

    /** 输入入口和活动页面，返回各 HTML 框架的位置、网址和 DOM。 */
    static List<PageData> snapshot(Page page, URI uri) {
        List<PageData> pages = new ArrayList<>();
        // 保留每份 HTML 正文，供配方按来源选择页面。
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
            // 从子框架逐层向上记录位置，后续点击可以重新定位这个框架。
            for (Frame child = frame; child.parentFrame() != null; child = child.parentFrame()) {
                path.addFirst(child.parentFrame().childFrames().indexOf(child));
            }
            pages.add(new PageData(uri, URI.create(address), path, frame.content()));
        }
        return List.copyOf(pages);
    }
}
