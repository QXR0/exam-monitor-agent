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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** 从网页快照中逐栏目提取公告。详情链接需要点击时，交给 Playwright 打开。 */
final class HtmlNoticeTool {
    private static final int CLICK_TIMEOUT_MS = 5_000;

    private HtmlNoticeTool() {}

    /** 输入配方和网页快照，返回各栏目的公告及诊断。点击链接时由浏览器工具打开并关闭页面。 */
    static List<NoticeResult> Extract(NoticeRecipe noticeRecipe, PageData pageData) {
        return Extract(noticeRecipe, pageData, false);
    }

    /** 输入配方、网页快照和是否限制为公网，返回各栏目的公告和诊断。 */
    static List<NoticeResult> Extract(NoticeRecipe noticeRecipe, PageData pageData, boolean publicOnly) {
        if (!noticeRecipe.html().link().clicksElement()) {
            return Extract(noticeRecipe, pageData, null);
        }

        // WithPage 打开入口后会调用 apply，把可以点击的页面传进来。
        return BrowserPageTool.WithPage(pageData.entryUrl(), publicOnly, new Function<Page, List<NoticeResult>>() {
            /** 输入已打开的页面，返回本次快照的栏目结果。 */
            @Override
            public List<NoticeResult> apply(Page page) {
                return Extract(noticeRecipe, pageData, page);
            }
        });
    }

    /** 输入配方、快照和点击用的页面，返回每个栏目的采集结果。直接读取链接时 page 可以为空。 */
    static List<NoticeResult> Extract(NoticeRecipe noticeRecipe, PageData pageData, Page page) {
        Document document = Jsoup.parse(pageData.body(), pageData.url().toString());
        NoticeRecipe.ModuleRule moduleRule = noticeRecipe.moduleRule();
        if (moduleRule == null) {
            // 配方指定了固定栏目名，整份网页就是一个栏目。
            NoticeResult noticeResult = ReadModule(noticeRecipe, document, noticeRecipe.module(), pageData, page);
            return List.of(noticeResult);
        }

        List<NoticeResult> noticeResults = new ArrayList<>();
        // 网页上可能有多个栏目，按页面顺序分别读取。
        for (Element moduleElement : document.select(moduleRule.selector())) {
            String moduleName = ReadModuleName(moduleElement, moduleRule);
            NoticeResult noticeResult = ReadModule(noticeRecipe, moduleElement, moduleName, pageData, page);
            noticeResults.add(noticeResult);
        }
        return List.copyOf(noticeResults);
    }

    /** 输入栏目元素和栏目规则，返回属于该栏目的第一个标题。找不到时返回空字符串。 */
    private static String ReadModuleName(Element moduleElement, NoticeRecipe.ModuleRule moduleRule) {
        // 栏目可能互相嵌套，只取最近的所属栏目为当前栏目的标题。
        for (Element heading : moduleElement.select(moduleRule.nameSelector())) {
            if (heading.closest(moduleRule.selector()) == moduleElement) {
                return heading.text().strip();
            }
        }
        return "";
    }

    /** 输入栏目名称、元素、配方和页面来源，返回这个栏目的公告以及每行遇到的问题。 */
    private static NoticeResult ReadModule(NoticeRecipe noticeRecipe, Element moduleElement, String moduleName,
                                          PageData pageData, Page page) {
        NoticeRecipe.HtmlRule htmlRule = noticeRecipe.html();
        NoticeRecipe.ModuleRule moduleRule = noticeRecipe.moduleRule();
        List<DateTimeFormatter> dateFormats = new ArrayList<>();
        NoticeRecipe.PublishedDate dateRule = htmlRule.publishedDate();
        if (dateRule != null && dateRule.formats() != null) {
            // 同一栏目的公告共用日期格式，提前按配方顺序准备好。
            for (String pattern : dateRule.formats()) {
                dateFormats.add(RecipeValidationTool.dateFormat(pattern));
            }
        }

        NoticeRows noticeRows = new NoticeRows();
        // 每行对应一条公告。子栏目的行由子栏目自己处理，以免在父栏目中重复计数。
        for (Element row : moduleElement.select(htmlRule.itemSelector())) {
            if (moduleRule != null && row.closest(moduleRule.selector()) != moduleElement) {
                continue;
            }
            String title = ReadTitle(row, htmlRule.title());
            String link = ReadLink(row, htmlRule.link(), title, pageData, page, noticeRows);
            ParsedDate date = ReadPublishedDate(row, dateRule, dateFormats);
            noticeRows.add(title, pageData.url(), link, date.value(), date.hasIssue());
        }
        return noticeRows.result(moduleName, pageData.url());
    }

    /** 输入公告行和标题规则，返回第一个有内容的标题。全部读空时返回空字符串。 */
    private static String ReadTitle(Element row, NoticeRecipe.Title titleRule) {
        Element titleElement = row.selectFirst(titleRule.selector());
        // 按配方顺序尝试，例如先读 title 属性，属性为空再读链接文字。
        for (NoticeRecipe.Read readRule : titleRule.read()) {
            String title = ReadValue(titleElement, readRule);
            if (!title.isEmpty()) {
                return title;
            }
        }
        return "";
    }

    /** 输入公告行、链接规则、标题和浏览器来源，返回链接。需要点击时把结果记入 noticeRows，失败时返回空字符串。 */
    private static String ReadLink(Element row, NoticeRecipe.Link linkRule, String title,
                                   PageData pageData, Page page, NoticeRows noticeRows) {
        Element linkElement = row.selectFirst(linkRule.selector());
        if (!linkRule.clicksElement()) {
            return ReadValue(linkElement, linkRule.read());
        }

        String onclick = "";
        if (linkElement != null) {
            onclick = linkElement.attr("onclick");
        }
        String detailUrl = "";
        String issue = "";
        try {
            if (title.isBlank() || onclick.isBlank()) {
                throw new IllegalStateException("缺少标题或 onclick");
            }
            if (linkRule.function() != null) {
                // 例如配方填写 openNotice 时，网页可以写 openNotice(42) 或 return openNotice(42)。
                String functionPattern = "^(?:return\\s+)?" + Pattern.quote(linkRule.function()) + "\\s*\\(";
                if (!Pattern.compile(functionPattern).matcher(onclick.stripLeading()).find()) {
                    throw new IllegalStateException("onclick 与配方指定的函数名不匹配");
                }
            }
            detailUrl = ClickForDetailUrl(pageData, page, linkElement, onclick);
        } catch (TimeoutError timeout) {
            issue = "等待定位、点击目标元素或加载详情页超时";
        } catch (PlaywrightException | IllegalStateException error) {
            issue = error.getMessage();
        }
        noticeRows.recordClick(title, onclick, detailUrl, issue);
        return detailUrl;
    }

    /** value 是公告中保存的日期，hasIssue 表示这一行需要记入日期诊断。 */
    private record ParsedDate(String value, boolean hasIssue) {}

    /** 输入公告行、可选日期规则和格式，返回日期及诊断标记。配置的格式都不匹配时保留原文。 */
    private static ParsedDate ReadPublishedDate(Element row, NoticeRecipe.PublishedDate dateRule,
                                               List<DateTimeFormatter> dateFormats) {
        if (dateRule == null) {
            return new ParsedDate("", false);
        }
        Element dateElement = row.selectFirst(dateRule.selector());
        String rawDate = ReadValue(dateElement, dateRule.read());
        if (rawDate.isEmpty()) {
            return new ParsedDate("", true);
        }
        if (dateFormats.isEmpty()) {
            return new ParsedDate(rawDate, false);
        }
        // 一个栏目可能混用多种日期格式，用第一个匹配的格式转成年-月-日。
        for (DateTimeFormatter dateFormat : dateFormats) {
            try {
                LocalDate publishedDate = LocalDate.parse(rawDate, dateFormat);
                return new ParsedDate(publishedDate.toString(), false);
            } catch (DateTimeParseException ignored) {
                // 当前格式不匹配，继续尝试下一种。
            }
        }
        return new ParsedDate(rawDate, true);
    }

    /** 输入网页元素和读取规则，返回去掉首尾空白的文字或属性值。没有匹配元素时返回空字符串。 */
    private static String ReadValue(Element element, NoticeRecipe.Read readRule) {
        if (element == null) {
            return "";
        }
        if (readRule.attr() == null) {
            return element.text().strip();
        }
        return element.attr(readRule.attr()).strip();
    }

    /** 输入快照、活动页面和原公告的点击元素及事件，返回实际打开的详情网址。无法确定网址时抛出异常。 */
    private static String ClickForDetailUrl(PageData pageData, Page page, Element linkElement, String onclick) {
        Frame listFrame = pageData.findFrame(page);
        if (listFrame == null) {
            // 上一条公告可能在原页面打开，先重新打开入口，找回列表。
            BrowserPageTool.navigate(page, pageData.entryUrl());
            listFrame = pageData.findFrame(page);
            if (listFrame == null) {
                throw new IllegalStateException("重新打开入口后未找到原栏目框架");
            }
        }
        String originalPageUrl = page.url();
        String originalListUrl = listFrame.url();
        Locator clickTarget = FindClickTarget(listFrame, linkElement, onclick);

        List<Page> popups = new ArrayList<>();
        Consumer<Page> popupListener = new Consumer<Page>() {
            /** 浏览器每打开一个弹窗就传入它，将它保存到本次点击的列表，无返回值。 */
            @Override
            public void accept(Page popup) {
                popups.add(popup);
            }
        };
        page.onPopup(popupListener);
        boolean foundDetailUrl = false;
        try {
            clickTarget.click(new Locator.ClickOptions().setTimeout(CLICK_TIMEOUT_MS));
            Frame detailFrame = WaitForDetailFrame(page, listFrame, popups, originalPageUrl, originalListUrl);
            detailFrame.waitForLoadState(LoadState.DOMCONTENTLOADED,
                    new Frame.WaitForLoadStateOptions().setTimeout(CLICK_TIMEOUT_MS));
            String detailUrl = detailFrame.url();
            if (!HasUrlChanged(originalPageUrl, detailUrl) || !HasUrlChanged(originalListUrl, detailUrl)) {
                throw new IllegalStateException("点击后未得到独立详情网址");
            }
            foundDetailUrl = true;
            return detailUrl;
        } finally {
            page.offPopup(popupListener);
            // 本次点击可能打开多个弹窗，逐个关闭，方便继续采集下一行。
            for (Page popup : popups) {
                if (!popup.isClosed()) {
                    popup.close();
                }
            }
            if (!foundDetailUrl && !page.isClosed()) {
                // 点击失败后可能留下遮挡列表的弹层，重新打开入口再处理下一条。
                BrowserPageTool.navigate(page, pageData.entryUrl());
            }
        }
    }

    /** 输入活动列表、快照中的链接元素和 onclick 原文，返回浏览器中对应的点击目标。 */
    private static Locator FindClickTarget(Frame listFrame, Element linkElement, String onclick) {
        // 将引号、反斜杠和换行转义为 CSS 属性选择器可识别的写法，保留实际函数和参数。
        String escapedOnclick = onclick.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\d ").replace("\n", "\\a ").replace("\f", "\\c ");
        Locator clickTarget = listFrame.locator("[onclick=\"" + escapedOnclick + "\"]");
        if (clickTarget.count() > 1) {
            // 多条公告可能用相同的 onclick。再按元素位置和文字核对，避免点错。
            clickTarget = clickTarget.and(listFrame.locator(linkElement.cssSelector()));
            if (clickTarget.count() != 1) {
                throw new IllegalStateException("多个元素具有相同 onclick，无法确认原公告");
            }
            String targetText = clickTarget.innerText().strip().replaceAll("\\s+", " ");
            if (!linkElement.text().equals(targetText)) {
                throw new IllegalStateException("多个元素具有相同 onclick，无法确认原公告");
            }
        }
        return clickTarget;
    }

    /** 输入可能发生跳转的页面、弹窗和点击前的网址，等待并返回详情框架。超时或详情已关闭时抛出异常。 */
    private static Frame WaitForDetailFrame(Page page, Frame listFrame, List<Page> popups,
                                            String originalPageUrl, String originalListUrl) {
        BooleanSupplier detailIsOpen = new BooleanSupplier() {
            /** 无参数。Playwright 在等待时调用，找到详情页就返回 true。 */
            @Override
            public boolean getAsBoolean() {
                return FindDetailFrame(page, listFrame, popups, originalPageUrl, originalListUrl) != null;
            }
        };
        try {
            page.waitForCondition(detailIsOpen, new Page.WaitForConditionOptions().setTimeout(CLICK_TIMEOUT_MS));
        } catch (TimeoutError timeout) {
            throw new IllegalStateException("已点击，未观察到独立的 HTTP(S) 详情网址", timeout);
        }
        Frame detailFrame = FindDetailFrame(page, listFrame, popups, originalPageUrl, originalListUrl);
        if (detailFrame == null) {
            throw new IllegalStateException("详情页已关闭");
        }
        return detailFrame;
    }

    /** 输入当前页面、列表框架、已打开的弹窗及点击前的网址，返回跳转后的详情框架，尚未出现时返回 null。 */
    private static Frame FindDetailFrame(Page page, Frame listFrame, List<Page> popups,
                                        String originalPageUrl, String originalListUrl) {
        // 先检查弹窗。弹窗打开时可能短暂停在空白页，等网址变为详情地址后再使用。
        for (Page popup : popups) {
            if (!popup.isClosed() && HasUrlChanged(originalListUrl, popup.url())
                    && HasUrlChanged(originalPageUrl, popup.url())) {
                return popup.mainFrame();
            }
        }
        if (HasUrlChanged(originalPageUrl, page.url())) {
            return page.mainFrame();
        }
        if (!listFrame.isDetached() && HasUrlChanged(originalListUrl, listFrame.url())) {
            return listFrame;
        }
        return null;
    }

    /** 输入跳转前后的网址，返回是否进入了另一个 HTTP(S) 地址。普通页内锚点不算跳转。 */
    private static boolean HasUrlChanged(String originalUrl, String currentUrl) {
        if (originalUrl.equals(currentUrl)) {
            return false;
        }
        if (!currentUrl.startsWith("http://") && !currentUrl.startsWith("https://")) {
            return false;
        }
        URI baseUrl = URI.create(originalUrl);
        String originalAddress = ModuleTool.navigationUrl(baseUrl, originalUrl);
        String currentAddress = ModuleTool.navigationUrl(baseUrl, currentUrl);
        return !originalAddress.equals(currentAddress);
    }
}
