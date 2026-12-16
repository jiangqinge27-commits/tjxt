package com.tianji.aigc.agent;

import cn.hutool.core.map.MapUtil;
import com.alibaba.dashscope.app.Application;
import com.alibaba.dashscope.app.ApplicationParam;
import com.alibaba.dashscope.app.ApplicationResult;
import com.alibaba.dashscope.utils.JsonUtils;
import io.reactivex.Flowable;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.Map;

/**
 * Legacy Bailian platform-agent manual test.
 * Secrets must be supplied through local environment variables and are never committed.
 */
@Disabled("Manual legacy Bailian test; set TJ_DASHSCOPE_API_KEY, TJ_BAILIAN_APP_ID and TJ_TEST_USER_TOKEN locally")
public class AppTest {

    @Test
    public void testAppCall() throws Exception {
        String apiKey = System.getenv("TJ_DASHSCOPE_API_KEY");
        String appId = System.getenv("TJ_BAILIAN_APP_ID");
        String userToken = System.getenv("TJ_TEST_USER_TOKEN");
        String toolId = System.getenv().getOrDefault("TJ_BAILIAN_COURSE_TOOL_ID", "");
        if (apiKey == null || appId == null || userToken == null) {
            throw new IllegalStateException("Missing manual test environment variables");
        }
        Map<String, Object> bizParams = MapUtil.<String, Object>builder()
                .put("user_defined_tokens", MapUtil.of(toolId,
                        MapUtil.of("user_token", userToken)))
                .build();
        ApplicationParam param = ApplicationParam.builder()
                .apiKey(apiKey)
                .appId(appId)
                .prompt("查询课程，id为：1880533253575225346")
                .incrementalOutput(true)
                .bizParams(JsonUtils.toJsonObject(bizParams))
                .build();
        Application application = new Application();
        Flowable<ApplicationResult> result = application.streamCall(param);
        result.blockingForEach(data -> System.out.printf("%s%n", data.getOutput().getText()));
    }
}
