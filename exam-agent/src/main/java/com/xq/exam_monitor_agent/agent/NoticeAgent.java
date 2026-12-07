package com.xq.exam_monitor_agent.agent;

import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.tool.NoticeTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;

public final class NoticeAgent {
    private NoticeAgent() {}

    /** 输入模型名称和栏目的配方列表，返回已注册公告采集工具的 Agent。 */
    public static HarnessAgent build(String model, List<NoticeRecipe> recipes) {
        Toolkit tools = new Toolkit();
        tools.registerTool(new NoticeTool(recipes));
        return HarnessAgent.builder()
                .name("exam-notice-agent")
                .sysPrompt("收到考试栏目网址时，调用 collectNotices，按返回的栏目整理公告和详情链接。")
                .model(model)
                .toolkit(tools)
                .disableWebTools()
                .build();
    }
}
