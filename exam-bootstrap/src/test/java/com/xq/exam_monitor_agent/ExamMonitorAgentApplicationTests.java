package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xq.exam_monitor_agent.tool.BrowserPageTool;
import com.xq.exam_monitor_agent.tool.BrowserPageTool.PageData;
import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ExamMonitorAgentApplicationTests {

    @Test
    public void testPlaywrightTool() {
        URI url = URI.create("http://bm.scs.gov.cn/pp/gkweb/core/web/ui/business/home/gkhome.html");
        List<PageData> results = BrowserPageTool.capture(url);
        boolean foundHomePage = false;
        for (PageData page : results) {
            if (url.equals(page.url()) && page.format() == BrowserPageTool.Format.HTML && !page.body().isBlank()) {
                foundHomePage = true;
                break;
            }
        }

  

        assertTrue(foundHomePage, "应采集到报名首页的 HTML");
    }
}
