package com.getjobs.worker.boss;

import com.getjobs.application.service.BossService;
import com.getjobs.worker.utils.PlaywrightUtil;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BossScrollLoadingTest {

    @Test
    void waitsAndContinuesLoadingWhenNextPageArrivesAfterStableRounds() {
        Boss boss = new Boss(mock(BossService.class), null, null);
        Page page = mock(Page.class);
        Locator cards = mock(Locator.class);
        Locator footer = mock(Locator.class);
        boss.setPage(page);

        when(page.locator("//ul[contains(@class, 'rec-job-list')]//li[contains(@class, 'job-card-box')]"))
                .thenReturn(cards);
        when(page.locator("div#footer, #footer")).thenReturn(footer);
        when(page.evaluate(anyString(), any())).thenReturn("innerHeight=900, scrollY=1200, scrollHeight=4000, hidden=false");
        // 首屏 15 条，连续 3 轮无新增后第二页到达变为 30 条，再稳定 3 轮后 footer 可见结束
        when(cards.count()).thenReturn(15, 15, 15, 15, 30, 30, 30, 30);
        when(footer.count()).thenReturn(1);
        when(footer.first()).thenReturn(footer);
        when(footer.isVisible()).thenReturn(false, false, false, false, false, false, true, true);

        try (var sleepMock = mockStatic(PlaywrightUtil.class)) {
            assertTrue(boss.scrollToLoadAllJobs("go"));

            sleepMock.verify(() -> PlaywrightUtil.sleepMillis(350L), atLeastOnce());
            sleepMock.verify(() -> PlaywrightUtil.sleepMillis(700L), atLeastOnce());
        }

        verify(cards, times(8)).count();
    }

    @Test
    @SuppressWarnings("unchecked")
    void triggersForceBottomAndNudgeUpBeforeStoppingWithoutFooter() {
        Boss boss = new Boss(mock(BossService.class), null, null);
        Page page = mock(Page.class);
        Locator cards = mock(Locator.class);
        Locator footer = mock(Locator.class);
        boss.setPage(page);

        when(page.locator("//ul[contains(@class, 'rec-job-list')]//li[contains(@class, 'job-card-box')]"))
                .thenReturn(cards);
        when(page.locator("div#footer, #footer")).thenReturn(footer);
        when(page.evaluate(anyString(), any())).thenReturn("innerHeight=0, scrollY=2400, scrollHeight=2400, hidden=true");
        when(cards.count()).thenReturn(15);
        when(footer.count()).thenReturn(0);

        try (var sleepMock = mockStatic(PlaywrightUtil.class)) {
            assertTrue(boss.scrollToLoadAllJobs("Golang"));
            sleepMock.verify(() -> PlaywrightUtil.sleepMillis(400L), times(1));
        }

        ArgumentCaptor<Object> optsCaptor = ArgumentCaptor.forClass(Object.class);
        verify(page, times(9)).evaluate(anyString(), optsCaptor.capture());
        List<Object> allOpts = optsCaptor.getAllValues();
        assertTrue(allOpts.stream().anyMatch(o -> Boolean.TRUE.equals(((Map<?, ?>) o).get("forceBottom"))));
        assertTrue(allOpts.stream().anyMatch(o -> Boolean.TRUE.equals(((Map<?, ?>) o).get("nudgeUp"))));
    }

    @Test
    void stopsImmediatelyWhenShouldStopCallbackIsTrue() {
        Boss boss = new Boss(mock(BossService.class), null, null);
        Page page = mock(Page.class);
        boss.setPage(page);
        AtomicBoolean stopped = new AtomicBoolean(true);
        boss.setShouldStopCallback(stopped::get);

        assertFalse(boss.scrollToLoadAllJobs("go"));
        verifyNoInteractions(page);
    }
}
