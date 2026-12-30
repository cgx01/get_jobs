package com.getjobs.worker.utils;

import com.getjobs.application.service.ConfigService;
import org.apache.hc.client5.http.fluent.Content;
import org.apache.hc.client5.http.fluent.Request;
import org.apache.hc.client5.http.fluent.Response;
import org.apache.hc.core5.http.ContentType;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class BotTest {

    @Test
    void buildTextPayloadEscapesQuotesBackslashesNewlinesUrlsAndChinese() {
        String rawMessage = "【Boss直聘风控熔断】触发原因：\"访问受限\"\n"
                + "本地路径：D:\\project\\get_jobs\\logs\r\n"
                + "预计恢复时间：2026-12-31 15:36\t请勿频繁刷新\n"
                + "当前页面：https://www.zhipin.com/web/passport/zp/verify.html?callbackUrl=https%3A%2F%2Fwww.zhipin.com%2Fweb%2Fgeek%2Fjobs%3Fquery%3Dgo";

        String payload = Bot.buildTextPayload(rawMessage);
        JSONObject parsed = new JSONObject(payload);

        assertEquals("text", parsed.getString("msgtype"));
        assertEquals(rawMessage, parsed.getJSONObject("text").getString("content"));
    }

    @Test
    void buildTextPayloadHandlesNullSafely() {
        JSONObject parsed = new JSONObject(Bot.buildTextPayload(null));
        assertEquals("text", parsed.getString("msgtype"));
        assertEquals("", parsed.getJSONObject("text").getString("content"));
    }

    @Test
    void sendMessageByTimePostsEscapedJsonWithUtf8Charset() throws Exception {
        ConfigService configService = mock(ConfigService.class);
        when(configService.getConfigValue("HOOK_URL"))
                .thenReturn("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=unit-test");
        when(configService.getConfigValue("BOT_IS_SEND")).thenReturn("true");

        Bot bot = new Bot(configService);
        Request request = mock(Request.class);
        Response response = mock(Response.class);
        Content content = mock(Content.class);

        when(request.bodyString(anyString(), any(ContentType.class))).thenReturn(request);
        when(request.execute()).thenReturn(response);
        when(response.returnContent()).thenReturn(content);
        when(content.asString()).thenReturn("{\"errcode\":0,\"errmsg\":\"ok\"}");

        String alert = "风控熔断：\"滑块验证\"\n路径：D:\\project\\get_jobs\nURL：https://www.zhipin.com/web/passport/zp/verify.html";
        try (var requestMock = mockStatic(Request.class)) {
            requestMock.when(() -> Request.post("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=unit-test"))
                    .thenReturn(request);

            Bot.sendMessageByTime(alert);
        }

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<ContentType> typeCaptor = ArgumentCaptor.forClass(ContentType.class);
        verify(request, times(1)).bodyString(bodyCaptor.capture(), typeCaptor.capture());

        JSONObject sentJson = new JSONObject(bodyCaptor.getValue());
        assertEquals("text", sentJson.getString("msgtype"));
        assertTrue(sentJson.getJSONObject("text").getString("content").endsWith(alert));

        ContentType sentType = typeCaptor.getValue();
        assertEquals("application/json", sentType.getMimeType());
        assertEquals(StandardCharsets.UTF_8, sentType.getCharset());
    }
}
