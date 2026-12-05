package com.xq.exam_monitor_agent;



import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import com.microsoft.playwright.*;
import com.xq.exam_monitor_agent.tool.*;


@SpringBootTest
class ExamMonitorAgentApplicationTests {

	//@Test
	public void testPalyWright(){
		Playwright playwright = Playwright.create();
		Browser browser=playwright.chromium().launch();
		Page page=browser.newPage();
		page.navigate("https://www.baidu.com");
		
		System.out.println(page.title());
		browser.close();
		playwright.close();
	}

	//@Test 
	public void testJsoup(){
		try{
			Document page=Jsoup.connect("https://www.nia.gov.cn/index.html").get();
			Elements rows=page.select("li");
			for(Element row:rows){
				Element link= row.selectFirst("a");
				if(link==null){
					continue;
				}
				String linkAttrValue=link.attr("href").strip();
				String title=link.text().strip();
				if(title.isBlank()||linkAttrValue.isBlank()){
					continue;
				}
				Element data=row.selectFirst("span");
				
				System.err.printf("link: %s, title: %s%n", linkAttrValue, title);
				
			}


			int a=0;
		
		}catch(Exception exception){
			exception.printStackTrace();
		}
	}
	@Test 
	public void testPlaywrightTool(){
		URI url = URI.create("http://bm.scs.gov.cn/pp/gkweb/core/web/ui/business/home/gkhome.html");
		var results = BrowserPageTool.capture(url);
		assertTrue(results.stream().anyMatch(page -> page.url().equals(url)
				&& page.contentType().equals("text/html") && !page.body().isBlank()),
				"应采集到报名首页的 HTML");
				int a=0;
	}

	

}
