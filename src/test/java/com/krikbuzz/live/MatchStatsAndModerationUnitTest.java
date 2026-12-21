package com.krikbuzz.live;

import com.krikbuzz.live.dto.ApiDtos.ScoreboardSnapshot;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.service.MatchStatsService;
import com.krikbuzz.live.service.ModerationService;
import com.krikbuzz.live.service.AiService;
import com.krikbuzz.live.config.AppProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MatchStatsAndModerationUnitTest {

    private final MatchStatsService statsService = new MatchStatsService();

    @Test
    void oversCountOnlyLegalBallsAndRunRateIsExact() {
        MatchEntity m = new MatchEntity();
        m.setId("demo");
        m.setTeamA("India");
        m.setTeamB("Australia");
        m.setCurrentInnings(1);
        m.setOversPerInnings(20);
        m.setStatus("LIVE");

        BallEntity b1 = ball(1, 1, 1, 1, "WIDE", 0, 1, false, false, "wd");
        BallEntity b2 = ball(2, 1, 1, 1, null, 4, 0, true, false, "4");
        BallEntity b3 = ball(3, 1, 1, 2, "NO_BALL", 1, 1, false, false, "nb");
        BallEntity b4 = ball(4, 1, 1, 2, null, 6, 0, true, false, "6");
        BallEntity b5 = ball(5, 1, 1, 3, null, 0, 0, true, true, "W");

        ScoreboardSnapshot snap = statsService.computeSnapshot(m, List.of(b1, b2, b3, b4, b5));

        assertEquals(13, snap.runs()); // 1 + 4 + 2 + 6 + 0
        assertEquals(1, snap.wickets());
        assertEquals(3, snap.legalBalls()); // wide & no-ball excluded
        assertEquals("0.3", snap.overs());
        assertEquals(26.0, snap.runRate()); // (13 * 6) / 3 = 26.0
        assertEquals(2, snap.nextPredictableOver()); // over 1 already started
    }

    @Test
    void bucketMappingMatchesSpec() {
        assertEquals("0-5", MatchStatsService.bucketForRuns(0));
        assertEquals("0-5", MatchStatsService.bucketForRuns(5));
        assertEquals("6-10", MatchStatsService.bucketForRuns(6));
        assertEquals("6-10", MatchStatsService.bucketForRuns(10));
        assertEquals("11+", MatchStatsService.bucketForRuns(11));
        assertEquals("11+", MatchStatsService.bucketForRuns(24));
    }

    @Test
    void moderationBlocksProfanityAndObfuscationButAllowsBanter() {
        AiService ai = new AiService(new AppProperties(), new ObjectMapper());
        ModerationService mod = new ModerationService(ai);

        assertTrue(mod.checkMessage("You are a b@st4rd!").blocked());
        assertTrue(mod.checkMessage("fuuuuck this umpire").blocked());
        assertTrue(mod.checkMessage("go die loser").blocked());
        assertFalse(mod.checkMessage("What a magnificent cover drive by Kohli!").blocked());
        assertFalse(mod.checkMessage("OH NO dropped catch! We need a wicket now!").blocked());
    }

    private BallEntity ball(long seq, int inn, int over, int ballInOver, String extraType,
                            int runsOffBat, int extraRuns, boolean legal, boolean wicket, String tag) {
        BallEntity b = new BallEntity();
        b.setMatchId("demo");
        b.setSeq(seq);
        b.setRoundNumber(1);
        b.setInnings(inn);
        b.setOverNumber(over);
        b.setBallInOver(ballInOver);
        b.setOverLabel((over - 1) + "." + ballInOver);
        b.setBatter("V. Kohli");
        b.setNonStriker("R. Sharma");
        b.setBowler("M. Starc");
        b.setExtraType(extraType);
        b.setRunsOffBat(runsOffBat);
        b.setExtraRuns(extraRuns);
        b.setTotalRuns(runsOffBat + extraRuns);
        b.setLegal(legal);
        b.setWicket(wicket);
        b.setWicketType(wicket ? "bowled" : null);
        b.setDismissedBatter(wicket ? "V. Kohli" : null);
        b.setEventTag(tag);
        return b;
    }
}
