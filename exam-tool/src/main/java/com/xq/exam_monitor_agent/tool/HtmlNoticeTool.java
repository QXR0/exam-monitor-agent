package com.xq.exam_monitor_agent.tool;

import com.microsoft.playwright.Frame;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.TimeoutError;
import com.microsoft.playwright.options.LoadState;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

final class HtmlNoticeTool {
    private HtmlNoticeTool() {}

    /** 输入配方和来源快照，按 DOM 栏目逐块返回结果；只有 onclick 规则需要活动浏览器。 */
    static List<NoticeResult> extract(NoticeRecipe recipe, PageData source) {
        if (recipe.html().link().clicksElement()) {
            return BrowserPageTool.withPage(source.entryUrl(), page -> extract(recipe, source, page));
        }
        return extract(recipe, source, null);
    }

    /** 输入快照、可选的活动页面和栏目规则，返回每个区块自己的名称、公告和诊断。 */
    static List<NoticeResult> extract(NoticeRecipe recipe, PageData source, Page page) {
        Document dom = Jsoup.parse(source.body(), source.url().toString());
        NoticeRecipe.ModuleRule module = recipe.moduleRule();
        if (module == null) {
            return List.of(parseModule(recipe, dom, recipe.module(), source, page));
        }
        List<NoticeResult> results = new ArrayList<>();
        for (Element block : dom.select(module.selector())) {
            String name = "";
            for (Element heading : block.select(module.nameSelector())) {
                if (heading.closest(module.selector()) == block) {
                    name = heading.text().strip();
                    break;
                }
            }
            results.add(parseModule(recipe, block, name, source, page));
        }
        return List.copyOf(results);
    }

    /** 输入单个栏目及其名称、原始快照和点击用的页面，返回该栏目内的公告及行级诊断。 */
    private static NoticeResult parseModule(NoticeRecipe recipe, Element block, String name, PageData source, Page page) {
        NoticeRecipe.HtmlRule list = recipe.html();
        NoticeRecipe.Title titleRule = list.title();
        NoticeRecipe.Link linkRule = list.link();
        NoticeRecipe.PublishedDate dateRule = list.publishedDate();
        List<DateTimeFormatter> formats = new ArrayList<>();
        if (dateRule != null && dateRule.formats() != null) {
            for (String pattern : dateRule.formats()) {
                formats.add(RecipeValidationTool.dateFormat(pattern));
            }
        }

        NoticeRows notices = new NoticeRows();
        for (Element row : block.select(list.itemSelector())) {
            if (recipe.moduleRule() != null && row.closest(recipe.moduleRule().selector()) != block) {
                continue; // 嵌套的子栏目有自己的标题和公告。
            }
            Element titleElement = row.selectFirst(titleRule.selector());
            String title = "";
            // 按配方顺序尝试，例如先读 title 属性，属性为空再读链接文字。
            for (NoticeRecipe.Read rule : titleRule.read()) {
                title = readValue(titleElement, rule);
                if (!title.isEmpty()) {
                    break;
                }
            }
            Element linkElement = row.selectFirst(linkRule.selector());
            String href = readValue(linkElement, linkRule.read());
            if (linkRule.clicksElement()) {
                String handler = linkElement == null ? "" : linkElement.attr("onclick");
                String issue = "";
                href = "";
                try {
                    if (title.isBlank() || handler.isBlank()) {
                        throw new IllegalStateException("缺少标题或 onclick");
                    }
                    if (linkRule.function() != null && !Pattern.compile("^(?:return\\s+)?"
                            + Pattern.quote(linkRule.function()) + "\\s*\\(").matcher(handler.stripLeading()).find()) {
                        throw new IllegalStateException("onclick 与配方指定的函数名不匹配");
                    }
                    href = clickedUrl(source, page, linkElement, handler);
                } catch (TimeoutError timeout) {
                    issue = "等待定位、点击目标元素或加载详情页超时";
                } catch (PlaywrightException | IllegalStateException error) {
                    issue = error.getMessage();
                }
                notices.recordClick(title, handler, href, issue);
            }
            String date = "";
            boolean dateIssue = false;
            if (dateRule != null) {
                Element dateElement = row.selectFirst(dateRule.selector());
                date = readValue(dateElement, dateRule.read());
                dateIssue = date.isEmpty() || !formats.isEmpty();
                for (DateTimeFormatter format : formats) {
                    try {
                        date = LocalDate.parse(date, format).toString();
                        dateIssue = false;
                        break;
                    } catch (DateTimeParseException ignored) {
                        // 继续尝试栏目配置的下一种格式。都失败时保留日期原文和行号。
                    }
                }
            }
            notices.add(title, source.url(), href, date, dateIssue);
        }
        return notices.result(name, source.url());
    }

    /** 输入来源、活动页面和快照中的点击目标，触发该行原有事件，返回弹窗、当前页或框架的实际详情网址。 */
    private static String clickedUrl(PageData source, Page page, Element element, String handler) {
        // 上一次点击可能已在当前页或 iframe 内跳转。重新打开原入口，恢复列表及其脚本环境。
        Frame frame = source.findFrame(page);
        if (frame == null) {
            BrowserPageTool.navigate(page, source.entryUrl());
            frame = source.findFrame(page);
        }
        if (frame == null) {
            throw new IllegalStateException("重新打开入口后未找到原栏目框架");
        }
        Frame listFrame = frame;
        String listUrl = listFrame.url();
        String topUrl = page.url();
        // 参数全部取自该行真实的 onclick。即使列表次序改变，也不按旧行号点击另一篇公告。
        String quoted = handler.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\d ").replace("\n", "\\a ").replace("\f", "\\c ");
        Locator target = frame.locator("[onclick=\"" + quoted + "\"]");
        if (target.count() > 1) {
            target = target.and(frame.locator(element.cssSelector()));
            if (target.count() != 1 || !element.text().equals(target.innerText().strip().replaceAll("\\s+", " "))) {
                throw new IllegalStateException("多个元素具有相同 onclick，无法确认原公告");
            }
        }
        List<Page> popups = new ArrayList<>();
        Consumer<Page> trackPopup = popups::add;
        page.onPopup(trackPopup);
        boolean resolved = false;
        try {
            target.click(new Locator.ClickOptions().setTimeout(5_000));
            try {
                page.waitForCondition(() -> destination(page, listFrame, popups, topUrl, listUrl) != null,
                        new Page.WaitForConditionOptions().setTimeout(5_000));
            } catch (TimeoutError noNavigation) {
                throw new IllegalStateException("已点击，未观察到独立的 HTTP(S) 详情网址", noNavigation);
            }
            Frame detail = destination(page, listFrame, popups, topUrl, listUrl);
            if (detail == null) {
                throw new IllegalStateException("详情页已关闭");
            }
            detail.waitForLoadState(LoadState.DOMCONTENTLOADED, new Frame.WaitForLoadStateOptions().setTimeout(5_000));
            String url = detail.url();
            if (!changedUrl(topUrl, url) || !changedUrl(listUrl, url)) {
                throw new IllegalStateException("点击后未得到独立详情网址");
            }
            resolved = true;
            return url;
        } finally {
            page.offPopup(trackPopup);
            for (Page popup : popups) {
                if (!popup.isClosed()) {
                    popup.close();
                }
            }
            if (!resolved && !page.isClosed()) {
                // 页内弹层可能遮挡下一行，失败后重开列表，使后续公告仍能点击。
                BrowserPageTool.navigate(page, source.entryUrl());
            }
        }
    }

    /** 输入点击前的网址及当前各页面，返回已经导航到详情地址的框架，等待期间返回 null。 */
    private static Frame destination(Page page, Frame frame, List<Page> popups, String topUrl, String listUrl) {
        for (Page popup : popups) {
            if (!popup.isClosed() && changedUrl(listUrl, popup.url()) && changedUrl(topUrl, popup.url())) {
                return popup.mainFrame();
            }
        }
        if (changedUrl(topUrl, page.url())) {
            return page.mainFrame();
        }
        return !frame.isDetached() && changedUrl(listUrl, frame.url()) ? frame : null;
    }

    /** 输入点击前后的地址，判断是否进入新的 HTTP(S) 页面或前端路由，忽略普通页内锚点。 */
    private static boolean changedUrl(String before, String after) {
        if (before.equals(after) || !(after.startsWith("https://") || after.startsWith("http://"))) {
            return false;
        }
        return !ModuleTool.navigationUrl(URI.create(before), before).equals(ModuleTool.navigationUrl(URI.create(before), after));
    }

    /** 输入匹配到的元素和读取规则，返回属性或正文。缺少元素时返回空字符串。 */
    private static String readValue(Element element, NoticeRecipe.Read rule) {
        if (element == null) {
            return "";
        }
        if (rule.attr() == null) {
            return element.text().strip();
        }
        return element.attr(rule.attr()).strip();
    }
}
