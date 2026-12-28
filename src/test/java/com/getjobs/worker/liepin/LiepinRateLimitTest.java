package com.getjobs.worker.liepin;

import com.getjobs.application.entity.LiepinConfigEntity;
import com.getjobs.application.mapper.LiepinConfigMapper;
import com.getjobs.application.service.LiepinService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LiepinRateLimitTest {

    @Test
    void resolvesWaitTimeWithDefault25() {
        assertEquals(25, Liepin.resolveWaitTimeSeconds(null));
        assertEquals(25, Liepin.resolveWaitTimeSeconds(0));
        assertEquals(25, Liepin.resolveWaitTimeSeconds(-3));
        assertEquals(30, Liepin.resolveWaitTimeSeconds(30));
    }

    @Test
    void samplesContactAndSkipPauseWithinExpectedRanges() {
        for (int i = 0; i < 100; i++) {
            int contact = Liepin.sampleContactPauseSeconds(25);
            assertTrue(contact >= 12 && contact <= 25, "expected 12..25, got " + contact);

            int skip = Liepin.sampleSkipPauseSeconds();
            assertTrue(skip >= 2 && skip <= 4, "expected 2..4, got " + skip);
        }
        assertEquals(1, Liepin.sampleContactPauseSeconds(1));
    }

    @Test
    void selectiveSavePreservesAndUpdatesWaitTime() {
        LiepinConfigMapper mapper = mock(LiepinConfigMapper.class);
        LiepinConfigEntity existing = new LiepinConfigEntity();
        existing.setId(1L);
        existing.setKeywords("[\"go\"]");
        existing.setWaitTime(25);
        when(mapper.selectOne(any())).thenReturn(existing);

        LiepinService service = new LiepinService(mapper, null, null, null);

        LiepinConfigEntity partialWithoutWaitTime = new LiepinConfigEntity();
        partialWithoutWaitTime.setCity("全国");
        LiepinConfigEntity preserved = service.saveOrUpdateFirstSelective(partialWithoutWaitTime);
        assertEquals(25, preserved.getWaitTime());

        LiepinConfigEntity partialWithWaitTime = new LiepinConfigEntity();
        partialWithWaitTime.setWaitTime(35);
        LiepinConfigEntity updated = service.saveOrUpdateFirstSelective(partialWithWaitTime);
        assertEquals(35, updated.getWaitTime());
    }
}
