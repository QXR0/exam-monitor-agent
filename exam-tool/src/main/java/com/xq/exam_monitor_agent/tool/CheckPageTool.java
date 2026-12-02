package com.xq.exam_monitor_agent.tool;

import java.net.http.HttpClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * 
 * CheckPageTool 
 * 参数：url
 * 功能：检查网页内容，获取公告信息
 * 结果：页面源码
 */

public class CheckPageTool {
    public static String checkPage(String url) throws Exception {
        String result = "";
        HttpClient httpclient=HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .build();
        HttpRequest request=HttpRequest.newBuilder()
                .uri(URI.create(url))
                .GET()
                .timeout(java.time.Duration.ofSeconds(10))
                .build();
        HttpResponse<String> response=httpclient.send(request,HttpResponse.BodyHandlers.ofString());
        result=response.body();
        int statusCode = response.statusCode();
        if(statusCode != 200){
            throw new Exception("网页请求失败，状态码："+statusCode);
        }
        System.out.println("网页内容："+result);
        
        return result;
    }
}
