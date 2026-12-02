package com.xq.exam_monitor_agent;
import com.xq.exam_monitor_agent.tool.CheckPageTool;



import java.net.InetSocketAddress;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.test.context.SpringBootTest;

import com.xq.exam_monitor_agent.agent.TestAgent;



@SpringBootTest
class ExamMonitorAgentApplicationTests {

	
	@Test
	void contextLoads(@Autowired TestAgent agentComponent) {
		try{
			String result= CheckPageTool.checkPage("https://www.baidu.com");
			//System.out.println("网页内容："+result);
		}catch(Exception e){
			e.printStackTrace();
		}
		
	}


	@Test
	@EnabledIfEnvironmentVariable(named = "EXAM_RUN_LIVE_MODEL_TEST", matches = "true")
	void liveModelDemo() {
		
        
       
		
	}

	@Test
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

}
