package com.xq.exam_monitor_agent;

import java.util.List;



/**
 * 
 * HtmlRecipeDTO 
 * 功能：HTML配方数据传输对象 将公告的信息存储
 * 结果：
 */
public class HtmlRecipeDTO {
    int schemaVersion;
    Request request;
    ListRule listRule;
    Identity identity;

    public HtmlRecipeDTO() {}

    public HtmlRecipeDTO(ListRule listRule) {
        this.listRule = listRule;
    }

    public record Request(String method){}
    public record ReadRule(String attr,Boolean text){}

    public record TitleRule(String selector,ReadRule readRule){}
    public record LinkRule(String selector,ReadRule readRule,String resolveAgainst){}
    public record DateRule(String selector,ReadRule readRule,List<String> formats){}
    public record ListRule(String itemSelector,TitleRule titleRule,LinkRule linkRule,DateRule dateRule){}
    public record Identity(String by) {}
    
}
