package com.xq.exam_monitor_agent;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xq.exam_monitor_agent.tool.CheckPageTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpHandlers;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import org.jsoup.Jsoup;



import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import org.springframework.boot.test.context.SpringBootTest;

import com.xq.exam_monitor_agent.agent.TestAgent;



@SpringBootTest
class ExamMonitorAgentApplicationTests {

	private static final String PAGE_URL = "https://example.org/exam/list.html";

	@Test
	@DisplayName("页面初始列表为空时，从公告接口读取 JSON")
	void readNoticesFromJsonApi() throws Exception {
		HttpServer server = startNoticeDemoServer();
		try (HttpClient client = HttpClient.newHttpClient()) {
			URI pageUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/notices");
			String html = CheckPageTool.checkPage(pageUrl.toString());
			assertTrue(Jsoup.parse(html).select("#notices > li").isEmpty());

			// 页面脚本里写着 fetch("/api/notices")，Java 可以直接请求这个地址。
			URI apiUrl = pageUrl.resolve("/api/notices");
			HttpRequest request = HttpRequest.newBuilder(apiUrl).GET().build();
			HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
			assertEquals(200, response.statusCode());

			JsonNode rows = new ObjectMapper().readTree(response.body());
			assertTrue(rows.isArray());
			List<Notice> notices = new ArrayList<>();
			for (JsonNode row : rows) {
				String title = row.get("title").asText();
				String link = pageUrl.resolve(row.get("url").asText()).toString();
				String date = row.get("date").asText();
				notices.add(new Notice(title, link, date));
			}

			Notice expected = new Notice("报名通知", pageUrl.resolve("/detail/123").toString(), "2026-12-03");
			assertEquals(List.of(expected), notices);
		} finally {
			server.stop(0);
		}
	}

	private HttpServer startNoticeDemoServer() throws Exception {
		String page = """
				<ul id="notices"></ul>
				<script type="module">
				    const response = await fetch("/api/notices");
				    const notices = await response.json();
				    for (const notice of notices) {
				        const link = document.createElement("a");
				        link.href = notice.url;
				        link.textContent = notice.title;
				        const row = document.createElement("li");
				        row.append(link, " " + notice.date);
				        document.querySelector("#notices").append(row);
				    }
				</script>
				""";
		String json = """
				[{"title":"报名通知","url":"/detail/123","date":"2026-12-03"}]
				""";
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/notices", HttpHandlers.of(200, Headers.of("Content-Type", "text/html; charset=UTF-8"), page));
		server.createContext("/api/notices", HttpHandlers.of(200, Headers.of("Content-Type", "application/json; charset=UTF-8"), json));
		server.start();
		return server;
	}

	//@Test
	@DisplayName("读取公告的完整标题、详情链接和日期")
	void recipeReadsNotice() {
		String html = """
				<ul class="notices">
				    <li>
				        <a href="123.html" title="考试报名时间通知">报名通知</a>
				        <span class="date">2026-12-03</span>
				    </li>
				</ul>
				""";

		List<Notice> notices = new RecipeExcutor().excuteRecipe(html, noticeRecipe(), PAGE_URL);

		Notice expected = new Notice("考试报名时间通知", "https://example.org/exam/123.html", "2026-12-03");
		assertEquals(List.of(expected), notices);
	}

	//@Test
	@DisplayName("缺少 title 属性时读取链接文字，缺日期的公告也保留")
	void recipeKeepsNoticeWithoutDate() {
		String html = """
				<ul class="notices">
				    <li><a href="/first.html">准考证打印通知</a></li>
				    <li><a href="/second.html">考场安排</a><span class="date">2026-12-05</span></li>
				</ul>
				""";

		List<Notice> notices = new RecipeExcutor().excuteRecipe(html, noticeRecipe(), PAGE_URL);

		Notice first = new Notice("准考证打印通知", "https://example.org/first.html", "");
		Notice second = new Notice("考场安排", "https://example.org/second.html", "2026-12-05");
		assertEquals(List.of(first, second), notices);
	}

	//@Test
	@DisplayName("跳过标题为空或链接无效的行，继续读取后面的公告")
	void recipeSkipsInvalidRows() {
		String html = """
				<ul class="notices">
				    <li><a href="empty-title.html"> </a></li>
				    <li><a href="">空链接</a></li>
				    <li><a href="#top">返回顶部</a></li>
				    <li><a href="mailto:exam@example.org">联系邮箱</a></li>
				    <li><a href="result.html">成绩查询</a></li>
				</ul>
				""";

		List<Notice> notices = new RecipeExcutor().excuteRecipe(html, noticeRecipe(), PAGE_URL);

		Notice expected = new Notice("成绩查询", "https://example.org/exam/result.html", "");
		assertEquals(List.of(expected), notices);
	}

	private HtmlRecipeDTO noticeRecipe() {
		var title = new HtmlRecipeDTO.TitleRule("a", new HtmlRecipeDTO.ReadRule("title", true));
		var link = new HtmlRecipeDTO.LinkRule("a", new HtmlRecipeDTO.ReadRule("href", false), "responseUrl");
		var date = new HtmlRecipeDTO.DateRule(".date", new HtmlRecipeDTO.ReadRule(null, true), List.of());

		HtmlRecipeDTO recipe = new HtmlRecipeDTO();
		recipe.listRule = new HtmlRecipeDTO.ListRule("ul.notices > li", title, link, date);
		return recipe;
	}

	
	//@Test
	void contextLoads(@Autowired TestAgent agentComponent) {
		try{
			String result= CheckPageTool.checkPage("https://www.hljea.org.cn/");
			System.out.println("网页内容："+result);
		}catch(Exception e){
			e.printStackTrace();
		}
		
	}

	
	//@Test
	@EnabledIfEnvironmentVariable(named = "EXAM_RUN_LIVE_MODEL_TEST", matches = "true")
	void liveModelDemo() {
		
        
       
		
	}

	//@Test
	void checkPageReadsNoticeTitle() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

		server.createContext("/notice", exchange -> {
        byte[] page = "<title>111测试公告</title>".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(200, page.length);
        try (var body = exchange.getResponseBody()) {
            body.write(page);
        }
    });

		server.start();

		try {
		 String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/notice";
       	 String html = CheckPageTool.checkPage(url);
		 org.junit.jupiter.api.Assertions.assertTrue(html.contains("<title>测试公告</title>"));
		} catch (Exception e) {
			e.printStackTrace();
		} finally {
			server.stop(0);
		}
		
	}

	@Test
    @DisplayName("抓取国家移民管理局通知公告首页，并解析公告")
    void fetchAndParseNiaNotices() throws Exception {
        String pageUrl = "https://www.nia.gov.cn/n741440/n741542/index.html";
        String html = CheckPageTool.checkPage(pageUrl);

        // 这个栏目的每条公告占一个 li，标题和链接在 a 标签里，日期在 span 里。
        var text = new HtmlRecipeDTO.ReadRule(null, true);
        var title = new HtmlRecipeDTO.TitleRule("a[href]", new HtmlRecipeDTO.ReadRule("title", true));
        var link = new HtmlRecipeDTO.LinkRule("a[href]", new HtmlRecipeDTO.ReadRule("href", false), "responseUrl");
        var date = new HtmlRecipeDTO.DateRule("span", text, List.of("uuuu-MM-dd"));
        HtmlRecipeDTO recipe = new HtmlRecipeDTO();
        recipe.listRule = new HtmlRecipeDTO.ListRule(".list_bd > ul > li", title, link, date);

        List<Notice> notices = new RecipeExcutor().excuteRecipe(html, recipe, pageUrl);

        assertFalse(notices.isEmpty(), "公告列表为空，请检查官网页面及列表选择器");
        for (Notice notice : notices) {
            assertFalse(notice.title().isBlank(), "公告标题为空");
            URI detailUrl = URI.create(notice.link());
            assertTrue(detailUrl.getHost() != null
                    && ("https".equals(detailUrl.getScheme()) || "http".equals(detailUrl.getScheme())), notice.link());
            LocalDate.parse(notice.date());
        }
        System.out.println("共解析到 " + notices.size() + " 条公告");
        notices.stream().limit(3).forEach(System.out::println);
    }

}
