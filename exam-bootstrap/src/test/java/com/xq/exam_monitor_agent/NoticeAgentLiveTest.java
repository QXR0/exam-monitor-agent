package com.xq.exam_monitor_agent;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xq.exam_monitor_agent.agent.NoticeAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.harness.agent.HarnessAgent;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NoticeAgentLiveTest {
    /** 输入 notice.url，打印来源预览、模型提交的配方和试采结果，至少提取一条公告时通过。 */
    @Test
    void generatesRecipeFromUrl() throws IOException {
        String url = "http://www.shsrcgzzx.com/";
        String model = System.getProperty("notice.model", "dashscope:qwen-plus");
        // 每次试采使用独立会话，下面的断言只统计本次网址产生的工具结果。
        RuntimeContext context = RuntimeContext.builder().sessionId(UUID.randomUUID().toString()).build();
        try (HarnessAgent agent = NoticeAgent.build(model)) {
            Msg reply = agent.call("请从这个入口查找考试公告，根据来源预览编写配方，校验并试采：" + url, context).block();
            assertNotNull(reply, "Agent 没有返回结果");
            boolean foundNotice = false;
            ObjectMapper json = new ObjectMapper();
            Set<String> tools = Set.of("captureSources", "validateRecipe", "extractNotices");
            // 从同一次运行的工具记录读出真实参数和结果，便于把配方与公告对照起来。
            for (Msg message : agent.getDelegate().getAgentState(context).getContext()) {
                for (ToolUseBlock call : message.getContentBlocks(ToolUseBlock.class)) {
                    if ("extractNotices".equals(call.getName())) {
                        System.out.println("试采配方 " + call.getInput().get("recipeJson"));
                    }
                }
                for (ToolResultBlock result : message.getContentBlocks(ToolResultBlock.class)) {
                    if (!tools.contains(result.getName())) {
                        continue;
                    }
                    for (ContentBlock output : result.getOutput()) {
                        if (output instanceof TextBlock text) {
                            System.out.println(result.getName() + " " + text.getText());
                            if ("extractNotices".equals(result.getName()) && result.getState() == ToolResultState.SUCCESS) {
                                for (JsonNode module : json.readTree(text.getText())) {
                                    if (!module.path("notices").isEmpty()) {
                                        foundNotice = true;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            System.out.println(reply.getTextContent());
            assertTrue(foundNotice, "没有配方试采出有效公告，请查看上面的来源预览和试采结果");
        }
    }
}
