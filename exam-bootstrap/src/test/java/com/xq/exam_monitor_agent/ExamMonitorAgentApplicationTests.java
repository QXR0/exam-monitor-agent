package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.xq.exam_monitor_agent.tool.BrowserPageTool;
import com.xq.exam_monitor_agent.tool.CheckPageTool.PageData;
import java.net.URI;
import java.util.List;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ExamMonitorAgentApplicationTests {

    // 手动练习：打开一个页面并查看标题。
    public void testPalyWright() {
        try (Playwright playwright = Playwright.create();
             Browser browser = playwright.chromium().launch()) {
            Page page = browser.newPage();
            page.navigate("https://www.baidu.com");
            System.out.println(page.title());
        }
    }

    // 手动练习：打印首页列表项中的标题和链接。
    public void testJsoup() {
        try {
            Document page = Jsoup.connect("https://www.nia.gov.cn/index.html").get();
            Elements rows = page.select("li");
            for (Element row : rows) {
                Element link = row.selectFirst("a");
                if (link == null) {
                    continue;
                }
                String href = link.attr("href").strip();
                String title = link.text().strip();
                if (!title.isBlank() && !href.isBlank()) {
                    System.err.printf("link: %s, title: %s%n", href, title);
                }
            }
        } catch (Exception exception) {
            exception.printStackTrace();
        }
    }

    @Test
    public void testPlaywrightTool() {
        URI url = URI.create("http://bm.scs.gov.cn/pp/gkweb/core/web/ui/business/home/gkhome.html");
        List<PageData> results = BrowserPageTool.capture(url);
        boolean foundHomePage = false;
        for (PageData page : results) {
            if (url.equals(page.url()) && "text/html".equals(page.contentType()) && !page.body().isBlank()) {
                foundHomePage = true;
                break;
            }
        }
        assertTrue(foundHomePage, "应采集到报名首页的 HTML");
    }
}
