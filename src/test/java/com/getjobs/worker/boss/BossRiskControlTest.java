package com.getjobs.worker.boss;

import com.getjobs.application.service.BossService;
import com.getjobs.worker.utils.Bot;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossRiskControlTest {

    private static final String REAL_RESTRICTED_BODY =
            "访问受限 抱歉，您暂时无法访问此页面 您的账户存在异常行为，已暂时被限制访问！ "
                    + "将于 2026-12-31 15:36 恢复正常 请勿频繁提交刷新请求";

    @Test
    void samplePauseRangesStayWithinExpectedBounds() {
        for (int i = 0; i < 500; i++) {
            int filtered = Boss.sampleFilteredPauseSeconds();
            assertTrue(filtered >= 4 && filtered <= 7,
                    "Expected filtered pause in [4, 7], got " + filtered);

            int batch = Boss.sampleBatchBreakSeconds();
            assertTrue(batch >= 12 && batch <= 20,
                    "Expected batch break in [12, 20], got " + batch);
        }
    }

    @Test
    void sleepSecondsWithStopCheckExitsEarlyWhenShouldStopFlipsTrue() {
        Boss boss = new Boss(mock(BossService.class), null, null);
        AtomicBoolean shouldStop = new AtomicBoolean(false);
        AtomicInteger sleepCalls = new AtomicInteger(0);
        boss.setShouldStopCallback(shouldStop::get);

        try (var sleepMock = mockStatic(PlaywrightUtil.class)) {
            sleepMock.when(() -> PlaywrightUtil.sleep(1)).thenAnswer(invocation -> {
                if (sleepCalls.incrementAndGet() >= 2) {
                    shouldStop.set(true);
                }
                return null;
            });

            boss.sleepSecondsWithStopCheck(10);

            assertEquals(2, sleepCalls.get());
            sleepMock.verify(() -> PlaywrightUtil.sleep(1), times(2));
        }
    }

    @Test
    void detectsAccessRestrictedPageWithoutFalsePositivesOnNormalJobPage() {
        assertTrue(Boss.isAccessRestrictedPage("https://www.zhipin.com/web/geek/jobs?query=go", REAL_RESTRICTED_BODY));
        assertTrue(Boss.isAccessRestrictedPage("https://www.zhipin.com/web/user/safe/block", ""));
        assertTrue(Boss.isAccessRestrictedPage("https://www.zhipin.com/access-limit.html", null));
        assertTrue(Boss.isAccessRestrictedPage("https://www.zhipin.com/web/geek/jobs", "访问受限\n抱歉，您暂时无法访问此页面"));

        assertFalse(Boss.isAccessRestrictedPage(
                "https://www.zhipin.com/web/geek/jobs?city=101020100&query=go",
                "岗位职责：负责高并发网关研发，排查接口访问受限、限流降级与超时重试问题。"));
        assertFalse(Boss.isAccessRestrictedPage("https://www.zhipin.com/web/geek/jobs", "正常岗位列表页面"));
        assertFalse(Boss.isAccessRestrictedPage(null, null));
    }

    @Test
    void extractsRestoreTimeWhenPresentAndReturnsNullOtherwise() {
        assertEquals("2026-12-31 15:36", Boss.extractRestoreTime(REAL_RESTRICTED_BODY));
        assertNull(Boss.extractRestoreTime("访问受限，抱歉，您暂时无法访问此页面"));
        assertNull(Boss.extractRestoreTime(null));
    }

    @Test
    void abortsImmediatelyOnSliderVerifyPageAndSendsSingleAlert() {
        BossService bossService = createMockBossService(Set.of());
        Boss boss = new Boss(bossService, null, null);
        boss.setConfig(createMultiKeywordMultiCityConfig());

        Page page = mock(Page.class);
        when(page.url()).thenReturn("https://www.zhipin.com/web/passport/zp/verify.html?callbackUrl=%2Fweb%2Fgeek%2Fjobs");
        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertTrue(boss.isRiskControlAborted());
            verify(page, times(1)).navigate(anyString(), any());
            verify(page, never()).waitForSelector(anyString(), any());

            ArgumentCaptor<String> alertCaptor = ArgumentCaptor.forClass(String.class);
            botMock.verify(() -> Bot.sendMessageByTime(alertCaptor.capture()), times(1));
            String alert = alertCaptor.getValue();
            assertTrue(alert.contains("滑块"));
            assertTrue(alert.contains("go"));
            assertTrue(alert.contains("verify.html"));
        }
    }

    @Test
    void abortsImmediatelyOnAccessRestrictedPageWithRestoreTimeAndNoRetry() {
        BossService bossService = createMockBossService(Set.of());
        Boss boss = new Boss(bossService, null, null);
        boss.setConfig(createMultiKeywordMultiCityConfig());

        Page page = mock(Page.class);
        Locator body = mock(Locator.class);
        when(page.url()).thenReturn("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go");
        when(page.locator("body")).thenReturn(body);
        when(body.innerText(any())).thenReturn(REAL_RESTRICTED_BODY);
        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertTrue(boss.isRiskControlAborted());
            verify(page, times(1)).navigate(anyString(), any());
            verify(page, never()).waitForSelector(anyString(), any());

            ArgumentCaptor<String> alertCaptor = ArgumentCaptor.forClass(String.class);
            botMock.verify(() -> Bot.sendMessageByTime(alertCaptor.capture()), times(1));
            String alert = alertCaptor.getValue();
            assertTrue(alert.contains("访问受限"));
            assertTrue(alert.contains("2026-12-31 15:36"));
            assertTrue(alert.contains("go"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void abortsOnThirdConsecutiveEmptyDetailWithoutContinuingRemainingCardsOrKeywords() {
        BossService bossService = createMockBossService(Set.of());
        Boss boss = new Boss(bossService, null, null);
        boss.setConfig(createMultiKeywordMultiCityConfig());

        Page page = createLoadedJobListPage("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go", 5);
        when(page.waitForResponse(any(Predicate.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.getArgument(1, Runnable.class).run();
            return null;
        });
        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertTrue(boss.isRiskControlAborted());
            assertEquals(3, boss.getCardsClickedInRun());
            verify(page, times(3)).waitForResponse(any(Predicate.class), any(Runnable.class));
            verify(page, times(1)).navigate(anyString(), any());

            ArgumentCaptor<String> alertCaptor = ArgumentCaptor.forClass(String.class);
            botMock.verify(() -> Bot.sendMessageByTime(alertCaptor.capture()), times(1));
            assertTrue(alertCaptor.getValue().contains("连续3次未获取到岗位详情"));
            assertTrue(alertCaptor.getValue().contains("go"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void appliesFilteredPauseOnEachFilteredCardAndBatchBreakAtTwentiethCard() {
        BossService bossService = createMockBossService(Set.of("外包"));
        Boss boss = spy(new Boss(bossService, null, null));
        doNothing().when(boss).appendRawJson(anyString());

        BossConfig config = new BossConfig();
        config.setCityCode(List.of("101020100"));
        config.setKeywords(List.of("go"));
        config.setWaitTime("10");
        config.setFilterDeadHR(true);
        boss.setConfig(config);

        Page page = createLoadedJobListPage("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go", 20);
        Response detailResp = mock(Response.class);
        when(detailResp.text()).thenReturn("""
                {
                  "zpData": {
                    "jobInfo": {
                      "jobName": "Go外包开发工程师",
                      "salaryDesc": "20-35K",
                      "encryptId": "enc-job-1",
                      "encryptUserId": "enc-user-1"
                    },
                    "brandComInfo": {
                      "brandName": "某技术服务公司"
                    },
                    "bossInfo": {
                      "name": "李女士",
                      "title": "招聘经理",
                      "activeTimeDesc": "刚刚活跃"
                    }
                  }
                }
                """);
        when(page.waitForResponse(any(Predicate.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.getArgument(1, Runnable.class).run();
            return detailResp;
        });

        boss.setPage(page);
        boss.prepare();

        try (var sleepMock = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertFalse(boss.isRiskControlAborted());
            assertEquals(20, boss.getCardsClickedInRun());

            ArgumentCaptor<Integer> pauseCaptor = ArgumentCaptor.forClass(Integer.class);
            verify(boss, times(21)).sleepSecondsWithStopCheck(pauseCaptor.capture());

            List<Integer> pauses = pauseCaptor.getAllValues();
            assertEquals(21, pauses.size());
            for (int idx = 0; idx < 20; idx++) {
                int filteredPause = pauses.get(idx);
                assertTrue(filteredPause >= 4 && filteredPause <= 7,
                        "Card #" + (idx + 1) + " filtered pause out of [4,7]: " + filteredPause);
            }
            int batchBreakPause = pauses.get(20);
            assertTrue(batchBreakPause >= 12 && batchBreakPause <= 20,
                    "Card #20 batch break pause out of [12,20]: " + batchBreakPause);

            int expectedMinimumSleepOneCalls = pauses.stream().mapToInt(Integer::intValue).sum();
            sleepMock.verify(() -> PlaywrightUtil.sleep(1), atLeast(expectedMinimumSleepOneCalls));
            botMock.verify(() -> Bot.sendMessageByTime(anyString()), never());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void resetsConsecutiveEmptyDetailsCounterAfterValidCardAndCoversAllFilterBranches() {
        BossService bossService = mock(BossService.class);
        when(bossService.getBlackJobs()).thenReturn(new HashSet<>(Set.of("外包")));
        when(bossService.getBlackCompanies()).thenReturn(new HashSet<>(Set.of("某黑名单公司")));
        when(bossService.getBlackRecruiters()).thenReturn(new HashSet<>(Set.of("猎头顾问")));

        Boss boss = spy(new Boss(bossService, null, null));
        doNothing().when(boss).appendRawJson(anyString());

        BossConfig config = new BossConfig();
        config.setCityCode(List.of("101020100"));
        config.setKeywords(List.of("go"));
        config.setWaitTime("10");
        config.setFilterDeadHR(true);
        boss.setConfig(config);

        // 7 cards: 2 empty -> 1 dead HR ("半年前活跃") -> 2 empty -> 1 blackCompany -> 1 blackRecruiter
        Page page = createLoadedJobListPage("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go", 7);
        Response deadHrResp = mockJsonDetail("Go后端工程师", "正常公司A", "技术总监", "半年前活跃");
        Response blackCompResp = mockJsonDetail("Go后端工程师", "某黑名单公司上海分部", "技术经理", "刚刚活跃");
        Response blackRecruiterResp = mockJsonDetail("Go后端工程师", "正常公司B", "资深猎头顾问", "今日活跃");

        AtomicInteger callIdx = new AtomicInteger(0);
        when(page.waitForResponse(any(Predicate.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.getArgument(1, Runnable.class).run();
            return switch (callIdx.getAndIncrement()) {
                case 0, 1 -> null;
                case 2 -> deadHrResp;
                case 3, 4 -> null;
                case 5 -> blackCompResp;
                case 6 -> blackRecruiterResp;
                default -> null;
            };
        });

        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertFalse(boss.isRiskControlAborted());
            assertEquals(7, boss.getCardsClickedInRun());
            verify(boss, times(7)).sleepSecondsWithStopCheck(intThat(sec -> sec >= 4 && sec <= 7));
            botMock.verify(() -> Bot.sendMessageByTime(anyString()), never());
        }
    }

    @Test
    void abortsImmediatelyWhenRedirectedToAccessRestrictedPageDuringScrolling() {
        BossService bossService = createMockBossService(Set.of());
        Boss boss = new Boss(bossService, null, null);
        boss.setConfig(createMultiKeywordMultiCityConfig());

        Page page = mock(Page.class);
        Locator body = mock(Locator.class);
        Locator cards = mock(Locator.class);
        Locator footer = mock(Locator.class);

        AtomicReference<String> currentBody = new AtomicReference<>("正常岗位列表内容");
        when(page.url()).thenReturn("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go");
        when(page.locator("body")).thenReturn(body);
        when(body.innerText(any())).thenAnswer(inv -> currentBody.get());

        when(page.locator("//ul[contains(@class, 'rec-job-list')]//li[contains(@class, 'job-card-box')]"))
                .thenReturn(cards);
        when(cards.count()).thenReturn(0);
        when(page.locator("div#footer, #footer")).thenReturn(footer);
        when(footer.count()).thenReturn(0);

        // Simulate Boss redirecting to the access-restricted page mid-scroll
        when(page.evaluate(anyString(), any())).thenAnswer(inv -> {
            currentBody.set(REAL_RESTRICTED_BODY);
            return "innerHeight=900, scrollY=0, scrollHeight=900, hidden=false";
        });

        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertTrue(boss.isRiskControlAborted());
            verify(page, times(1)).navigate(anyString(), any());
            verify(page, never()).locator(Locators.JOB_LIST_SELECTOR);

            ArgumentCaptor<String> alertCaptor = ArgumentCaptor.forClass(String.class);
            botMock.verify(() -> Bot.sendMessageByTime(alertCaptor.capture()), times(1));
            String alert = alertCaptor.getValue();
            assertTrue(alert.contains("访问受限"));
            assertTrue(alert.contains("2026-12-31 15:36"));
            assertTrue(alert.contains("go"));
        }
    }

    @Test
    void abortsImmediatelyWhenRedirectedToSliderVerifyPageDuringScrolling() {
        BossService bossService = createMockBossService(Set.of());
        Boss boss = new Boss(bossService, null, null);
        boss.setConfig(createMultiKeywordMultiCityConfig());

        Page page = mock(Page.class);
        Locator body = mock(Locator.class);
        Locator cards = mock(Locator.class);
        Locator footer = mock(Locator.class);

        AtomicReference<String> currentUrl =
                new AtomicReference<>("https://www.zhipin.com/web/geek/jobs?city=101020100&query=go");
        when(page.url()).thenAnswer(inv -> currentUrl.get());
        when(page.locator("body")).thenReturn(body);
        when(body.innerText(any())).thenReturn("正常岗位列表内容");

        when(page.locator("//ul[contains(@class, 'rec-job-list')]//li[contains(@class, 'job-card-box')]"))
                .thenReturn(cards);
        when(cards.count()).thenReturn(0);
        when(page.locator("div#footer, #footer")).thenReturn(footer);
        when(footer.count()).thenReturn(0);

        // Simulate Boss redirecting to verify.html mid-scroll
        when(page.evaluate(anyString(), any())).thenAnswer(inv -> {
            currentUrl.set("https://www.zhipin.com/web/passport/zp/verify.html?callbackUrl=%2Fweb%2Fgeek%2Fjobs");
            return "innerHeight=900, scrollY=0, scrollHeight=900, hidden=false";
        });

        boss.setPage(page);
        boss.prepare();

        try (var ignoredSleep = mockStatic(PlaywrightUtil.class);
             var botMock = mockStatic(Bot.class)) {
            int delivered = boss.execute();

            assertEquals(0, delivered);
            assertTrue(boss.isRiskControlAborted());
            verify(page, times(1)).navigate(anyString(), any());
            verify(page, never()).locator(Locators.JOB_LIST_SELECTOR);

            ArgumentCaptor<String> alertCaptor = ArgumentCaptor.forClass(String.class);
            botMock.verify(() -> Bot.sendMessageByTime(alertCaptor.capture()), times(1));
            String alert = alertCaptor.getValue();
            assertTrue(alert.contains("滑块"));
            assertTrue(alert.contains("verify.html"));
            assertTrue(alert.contains("go"));
        }
    }

    private static Response mockJsonDetail(String jobName, String brandName, String bossTitle, String activeTimeDesc) {
        Response resp = mock(Response.class);
        when(resp.text()).thenReturn(String.format("""
                {
                  "zpData": {
                    "jobInfo": {
                      "jobName": "%s",
                      "salaryDesc": "25-40K",
                      "encryptId": "enc-%s",
                      "encryptUserId": "usr-%s"
                    },
                    "brandComInfo": {
                      "brandName": "%s"
                    },
                    "bossInfo": {
                      "name": "王先生",
                      "title": "%s",
                      "activeTimeDesc": "%s"
                    }
                  }
                }
                """, jobName, brandName, bossTitle, brandName, bossTitle, activeTimeDesc));
        return resp;
    }

    private static BossService createMockBossService(Set<String> blackJobs) {
        BossService bossService = mock(BossService.class);
        when(bossService.getBlackCompanies()).thenReturn(new HashSet<>());
        when(bossService.getBlackRecruiters()).thenReturn(new HashSet<>());
        when(bossService.getBlackJobs()).thenReturn(new HashSet<>(blackJobs));
        return bossService;
    }

    private static BossConfig createMultiKeywordMultiCityConfig() {
        BossConfig config = new BossConfig();
        config.setCityCode(List.of("101020100", "101210100"));
        config.setKeywords(List.of("go", "Golang"));
        config.setWaitTime("10");
        config.setFilterDeadHR(true);
        return config;
    }

    private static Page createLoadedJobListPage(String url, int cardCount) {
        Page page = mock(Page.class);
        Locator body = mock(Locator.class);
        Locator cards = mock(Locator.class);
        Locator cardItem = mock(Locator.class);
        Locator footer = mock(Locator.class);

        when(page.url()).thenReturn(url);
        when(page.locator("body")).thenReturn(body);
        when(body.innerText(any())).thenReturn("正常岗位列表内容");

        when(page.locator("//ul[contains(@class, 'rec-job-list')]//li[contains(@class, 'job-card-box')]"))
                .thenReturn(cards);
        when(page.locator(Locators.JOB_LIST_SELECTOR)).thenReturn(cards);
        when(cards.count()).thenReturn(cardCount);
        when(cards.nth(anyInt())).thenReturn(cardItem);

        when(page.locator("div#footer, #footer")).thenReturn(footer);
        when(footer.count()).thenReturn(1);
        when(footer.first()).thenReturn(footer);
        when(footer.isVisible()).thenReturn(true);

        when(page.evaluate(anyString(), any())).thenReturn("innerHeight=900, scrollY=2000, scrollHeight=2000, hidden=false");
        return page;
    }
}
