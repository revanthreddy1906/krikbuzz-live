package com.krikbuzz.live.service;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.model.BallEntity;
import com.krikbuzz.live.model.MatchEntity;
import com.krikbuzz.live.model.Role;
import com.krikbuzz.live.model.UserEntity;
import com.krikbuzz.live.repository.BallRepository;
import com.krikbuzz.live.repository.MatchRepository;
import com.krikbuzz.live.repository.UserRepository;
import com.krikbuzz.live.security.PasswordService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Random;

/**
 * Seeds optional admin/demo-fan accounts plus a CREX / Cricbuzz-style match schedule:
 * - LIVE: always-live `demo` match + `mumbai-chennai-t20`
 * - UPCOMING: 3 future scheduled fixtures with dates/times
 * - COMPLETED (Recent/Previous): 2 finished matches with stored ball-by-ball scorecards
 */
@Component
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final UserRepository userRepository;
    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final PasswordService passwordService;
    private final MatchEngineService matchEngineService;
    private final AppProperties properties;

    public DataSeeder(
            UserRepository userRepository,
            MatchRepository matchRepository,
            BallRepository ballRepository,
            PasswordService passwordService,
            MatchEngineService matchEngineService,
            AppProperties properties
    ) {
        this.userRepository = userRepository;
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.passwordService = passwordService;
        this.matchEngineService = matchEngineService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedAdmin();
        seedDemoFan();

        Instant now = Instant.now();

        // ---- LIVE MATCHES ----
        seedOrUpdateMeta("demo",
                "India vs Australia · Live Demo T20",
                "India", "IND",
                "Australia", "AUS",
                "Wankhede Stadium, Mumbai",
                "T20", properties.getSimulator().getOversPerInnings(),
                "LIVE", true,
                "India won the toss and elected to bat first",
                null,
                "IND vs AUS T20I Series 2026", "2nd T20I",
                now.minus(Duration.ofMinutes(25))
        );
        seedOrUpdateMeta("mumbai-chennai-t20",
                "Mumbai Mavericks vs Chennai Kings",
                "Mumbai Mavericks", "MM",
                "Chennai Kings", "CK",
                "M. A. Chidambaram Stadium, Chennai",
                "T20", 20,
                "LIVE", false,
                "Mumbai Mavericks won the toss and elected to bat first",
                null,
                "Premier T20 League 2026", "Match 14",
                now.minus(Duration.ofMinutes(40))
        );

        // ---- UPCOMING (FUTURE) MATCHES ----
        seedOrUpdateMeta("ind-eng-t20",
                "India vs England",
                "India", "IND",
                "England", "ENG",
                "Narendra Modi Stadium, Ahmedabad",
                "T20", 20,
                "UPCOMING", false,
                "Toss 30 mins before start",
                null,
                "IND vs ENG T20I Series 2026", "1st T20I",
                now.plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
        );
        seedOrUpdateMeta("pak-nz-odi",
                "Pakistan vs New Zealand",
                "Pakistan", "PAK",
                "New Zealand", "NZ",
                "Gaddafi Stadium, Lahore",
                "ODI", 50,
                "UPCOMING", false,
                "Toss 30 mins before start",
                null,
                "Tri-Nation ODI Series 2026", "2nd ODI",
                now.plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
        );
        seedOrUpdateMeta("rcb-kkr-t20",
                "Bengaluru Challengers vs Kolkata Knights",
                "Bengaluru Challengers", "BC",
                "Kolkata Knights", "KK",
                "M. Chinnaswamy Stadium, Bengaluru",
                "T20", 20,
                "UPCOMING", false,
                "Toss 30 mins before start",
                null,
                "Premier T20 League 2026", "Match 18",
                now.plus(5, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
        );

        // ---- COMPLETED (PREVIOUS / RECENT) MATCHES ----
        seedOrUpdateMeta("ind-sa-t20-prev",
                "India vs South Africa",
                "India", "IND",
                "South Africa", "SA",
                "M. Chinnaswamy Stadium, Bengaluru",
                "T20", 20,
                "COMPLETED", false,
                "India won the toss and elected to bat first",
                "India won by 18 runs",
                "IND vs SA T20I Series 2026", "3rd T20I",
                now.minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
        );
        if (needsArchiveV2Seed("ind-sa-t20-prev")) {
            seedCompletedMatchSummaryBalls("ind-sa-t20-prev",
                    new String[]{"R. Sharma", "Y. Jaiswal", "V. Kohli", "S. Yadav", "H. Pandya", "R. Pant", "R. Jadeja"},
                    new String[]{"K. Rabada", "M. Jansen", "K. Maharaj", "A. Nortje", "L. Ngidi"},
                    new String[]{"Q. de Kock", "R. Hendricks", "A. Markram", "H. Klaasen", "D. Miller", "T. Stubbs", "M. Jansen", "K. Maharaj", "K. Rabada"},
                    new String[]{"J. Bumrah", "A. Singh", "H. Pandya", "K. Yadav", "A. Patel"},
                    188, 5, 170, 8, 202601L,
                    "India defended 189 with disciplined death bowling.",
                    "South Africa fought hard in the chase but finished 18 runs short."
            );
        }

        seedOrUpdateMeta("aus-eng-t20-prev",
                "Australia vs England",
                "Australia", "AUS",
                "England", "ENG",
                "Melbourne Cricket Ground, Melbourne",
                "T20", 20,
                "COMPLETED", false,
                "England won the toss and elected to field first",
                "England won by 4 wickets",
                "Ashes T20 Series 2026", "1st T20I",
                now.minus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS)
        );
        if (needsArchiveV2Seed("aus-eng-t20-prev")) {
            seedCompletedMatchSummaryBalls("aus-eng-t20-prev",
                    new String[]{"T. Head", "M. Marsh", "S. Smith", "G. Maxwell", "M. Stoinis", "T. David", "M. Wade", "P. Cummins"},
                    new String[]{"J. Archer", "M. Wood", "A. Rashid", "S. Curran", "L. Livingstone"},
                    new String[]{"P. Salt", "J. Buttler", "W. Jacks", "H. Brook", "L. Livingstone", "S. Curran", "M. Ali"},
                    new String[]{"M. Starc", "J. Hazlewood", "P. Cummins", "A. Zampa", "G. Maxwell"},
                    162, 7, 165, 6, 202602L,
                    "Australia posted a competitive 162/7 on a lively MCG deck.",
                    "England chased down 163 with 4 wickets in hand."
            );
        }

        // Ensure demo match has a lively opening over immediately on first boot
        MatchEntity demo = matchRepository.findById("demo").orElse(null);
        if (demo != null && demo.getLastSeq() == 0 && properties.getSimulator().isEnabled()) {
            log.info("Seeding opening deliveries for always-live 'demo' match...");
            for (int i = 0; i < 4; i++) {
                matchEngineService.simulateNextBall("demo", null);
            }
        }
    }

    private boolean needsArchiveV2Seed(String matchId) {
        List<BallEntity> existing = ballRepository.findByMatchIdAndRoundNumberOrderBySeqAsc(matchId, 1);
        if (existing.isEmpty()) return true;
        if (!"archive-v2".equals(existing.get(0).getCommentarySource())) {
            ballRepository.deleteAll(existing);
            ballRepository.flush();
            return true;
        }
        return false;
    }

    private void seedCompletedMatchSummaryBalls(
            String matchId,
            String[] inn1Batters, String[] inn1Bowlers,
            String[] inn2Batters, String[] inn2Bowlers,
            int inn1Total, int inn1Wkts, int inn2Total, int inn2Wkts,
            long seed, String inn1Note, String inn2Note
    ) {
        Random rng = new Random(seed);
        long seq = 0;
        seq = addRealisticInnings(matchId, seq, 1, inn1Batters, inn1Bowlers, inn1Total, inn1Wkts, rng, inn1Note);
        seq = addRealisticInnings(matchId, seq, 2, inn2Batters, inn2Bowlers, inn2Total, inn2Wkts, rng, inn2Note);

        MatchEntity m = matchRepository.findById(matchId).orElse(null);
        if (m != null) {
            m.setLastSeq(seq);
            m.setCurrentInnings(2);
            m.setStatus("COMPLETED");
            matchRepository.save(m);
        }
    }

    /**
     * Generates a realistic 120-ball (20.0 overs) T20 innings containing a natural mix of
     * dots (0), singles (1), doubles (2), triples (3), fours (4), sixes (6), and wickets (W)
     * that sums EXACTLY to targetRuns and targetWkts.
     */
    private long addRealisticInnings(
            String matchId, long startSeq, int innings,
            String[] batters, String[] bowlers,
            int targetRuns, int targetWkts, Random rng, String note
    ) {
        int legalBalls = 120;
        int[] runs = new int[legalBalls];
        boolean[] wickets = new boolean[legalBalls];

        // 1. Place realistic wicket slots spread through the innings
        int placedWkts = 0;
        while (placedWkts < targetWkts) {
            int slot = 8 + rng.nextInt(legalBalls - 12);
            if (!wickets[slot]) {
                wickets[slot] = true;
                placedWkts++;
            }
        }

        // 2. Build realistic run outcomes (0, 1, 2, 3, 4, 6) matching exact targetRuns
        int[] pool = {0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 2, 3, 4, 4, 6};
        int sum = 0;
        for (int i = 0; i < legalBalls; i++) {
            if (wickets[i]) {
                runs[i] = 0;
                continue;
            }
            int r = pool[rng.nextInt(pool.length)];
            runs[i] = r;
            sum += r;
        }

        // Adjust smoothly (using realistic boundaries/dots, not strings of 1s) until exact match
        int guard = 0;
        while (sum != targetRuns && guard < 2000) {
            guard++;
            int i = rng.nextInt(legalBalls);
            if (wickets[i]) continue;
            int diff = targetRuns - sum;
            if (diff > 0) {
                if (diff >= 6 && runs[i] == 0) { runs[i] = 6; sum += 6; }
                else if (diff >= 4 && runs[i] == 0) { runs[i] = 4; sum += 4; }
                else if (diff >= 2 && runs[i] == 0) { runs[i] = 2; sum += 2; }
                else if (diff >= 2 && runs[i] == 2) { runs[i] = 4; sum += 2; }
                else if (diff >= 1 && runs[i] == 0) { runs[i] = 1; sum += 1; }
                else if (diff >= 1 && runs[i] == 1) { runs[i] = 2; sum += 1; }
            } else {
                int need = -diff;
                if (need >= 6 && runs[i] == 6) { runs[i] = 0; sum -= 6; }
                else if (need >= 4 && runs[i] == 4) { runs[i] = 0; sum -= 4; }
                else if (need >= 2 && runs[i] == 6) { runs[i] = 4; sum -= 2; }
                else if (need >= 2 && runs[i] == 4) { runs[i] = 2; sum -= 2; }
                else if (need >= 2 && runs[i] == 2) { runs[i] = 0; sum -= 2; }
                else if (need >= 1 && runs[i] == 1) { runs[i] = 0; sum -= 1; }
                else if (need >= 1 && runs[i] == 2) { runs[i] = 1; sum -= 1; }
                else if (need >= 1 && runs[i] == 3) { runs[i] = 2; sum -= 1; }
            }
        }
        // Final 1-run nudge safety if needed
        for (int i = 0; i < legalBalls && sum != targetRuns; i++) {
            if (wickets[i]) continue;
            if (sum < targetRuns && runs[i] < 6) { runs[i]++; sum++; }
            else if (sum > targetRuns && runs[i] > 0) { runs[i]--; sum--; }
        }

        // 3. Emit balls with realistic strike rotation, batting lineup progression, and bowler rotation
        long seq = startSeq;
        int runsSoFar = 0;
        int wktsSoFar = 0;
        int strikerIdx = 0;
        int nonStrikerIdx = 1;
        int nextBatterIdx = 2;
        String[] wicketTypes = {"caught", "bowled", "lbw", "caught", "stumped"};

        for (int i = 0; i < legalBalls; i++) {
            seq++;
            int overNum = (i / 6) + 1;
            int ballInOver = (i % 6) + 1;
            String overLabel = (overNum - 1) + "." + ballInOver;
            String oversAfter = MatchStatsService.formatOvers(i + 1);
            String batter = batters[Math.min(strikerIdx, batters.length - 1)];
            String nonStriker = batters[Math.min(nonStrikerIdx, batters.length - 1)];
            String bowler = bowlers[(overNum - 1) % bowlers.length];

            int r = runs[i];
            boolean isWicket = wickets[i];
            runsSoFar += r;
            if (isWicket) wktsSoFar++;

            BallEntity b = new BallEntity();
            b.setMatchId(matchId);
            b.setSeq(seq);
            b.setRoundNumber(1);
            b.setInnings(innings);
            b.setOverNumber(overNum);
            b.setBallInOver(ballInOver);
            b.setOverLabel(overLabel);
            b.setBatter(batter);
            b.setNonStriker(nonStriker);
            b.setBowler(bowler);
            b.setRunsOffBat(r);
            b.setExtraRuns(0);
            b.setExtraType(null);
            b.setTotalRuns(r);
            b.setLegal(true);
            b.setWicket(isWicket);
            String wt = isWicket ? wicketTypes[rng.nextInt(wicketTypes.length)] : null;
            b.setWicketType(wt);
            b.setDismissedBatter(isWicket ? batter : null);
            b.setScoreAfterRuns(runsSoFar);
            b.setScoreAfterWickets(wktsSoFar);
            b.setOversAfter(oversAfter);
            b.setEventTag(isWicket ? "W" : String.valueOf(r));
            b.setCommentary(i == legalBalls - 1 ? note : buildArchiveCommentary(batter, bowler, r, isWicket, wt, runsSoFar, wktsSoFar, oversAfter));
            b.setCommentarySource("archive-v2");
            ballRepository.save(b);

            if (isWicket) {
                strikerIdx = Math.min(nextBatterIdx, batters.length - 1);
                nextBatterIdx++;
            } else if (r % 2 == 1) {
                int tmp = strikerIdx;
                strikerIdx = nonStrikerIdx;
                nonStrikerIdx = tmp;
            }
            if (ballInOver == 6) {
                int tmp = strikerIdx;
                strikerIdx = nonStrikerIdx;
                nonStrikerIdx = tmp;
            }
        }
        return seq;
    }

    private String buildArchiveCommentary(
            String batter, String bowler, int runs, boolean wicket, String wicketType,
            int scoreRuns, int scoreWkts, String oversAfter
    ) {
        if (wicket) {
            return String.format("WICKET! %s is %s off %s! Score %d/%d (%s ov).",
                    batter, wicketType, bowler, scoreRuns, scoreWkts, oversAfter);
        }
        if (runs == 6) {
            return String.format("SIX! %s smashes %s high over the boundary! %d/%d (%s ov).",
                    batter, bowler, scoreRuns, scoreWkts, oversAfter);
        }
        if (runs == 4) {
            return String.format("FOUR! Cracking shot by %s off %s to the fence. %d/%d (%s ov).",
                    batter, bowler, scoreRuns, scoreWkts, oversAfter);
        }
        if (runs == 0) {
            return String.format("Dot ball. Good length from %s to %s. %d/%d (%s ov).",
                    bowler, batter, scoreRuns, scoreWkts, oversAfter);
        }
        return String.format("%s takes %d run%s off %s. %d/%d (%s ov).",
                batter, runs, runs == 1 ? "" : "s", bowler, scoreRuns, scoreWkts, oversAfter);
    }

    private void seedAdmin() {
        String adminEmail = properties.getAdmin().getEmail().trim().toLowerCase();
        String adminPassword = properties.getAdmin().getPassword();
        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("ADMIN_PASSWORD not set — skipping default admin account seeding. Set ADMIN_EMAIL and ADMIN_PASSWORD env vars to create an admin account.");
            return;
        }
        if (!userRepository.existsByEmailIgnoreCase(adminEmail)) {
            UserEntity admin = new UserEntity(
                    adminEmail,
                    properties.getAdmin().getName(),
                    passwordService.hash(adminPassword),
                    Role.ADMIN
            );
            userRepository.save(admin);
            log.info("Seeded admin account: {}", adminEmail);
        }
    }

    private void seedDemoFan() {
        String fanEmail = System.getenv().getOrDefault("DEMO_FAN_EMAIL", "fan@krikbuzz.live").trim().toLowerCase();
        if (!userRepository.existsByEmailIgnoreCase(fanEmail)) {
            String fanPass = System.getenv().getOrDefault("DEMO_FAN_PASSWORD", "Fan@1234");
            String fanName = System.getenv().getOrDefault("DEMO_FAN_NAME", "Demo Fan");
            userRepository.save(new UserEntity(fanEmail, fanName, passwordService.hash(fanPass), Role.FAN));
            log.info("Seeded demo fan account: {}", fanEmail);
        }
    }

    private boolean seedOrUpdateMeta(
            String id, String title, String teamA, String teamAShort,
            String teamB, String teamBShort, String venue, String format, int overs,
            String status, boolean autoSim, String tossNote, String resultNote,
            String seriesName, String matchNumber, Instant scheduledAt
    ) {
        var existingOpt = matchRepository.findById(id);
        if (existingOpt.isPresent()) {
            MatchEntity existing = existingOpt.get();
            boolean changed = false;
            if (existing.getSeriesName() == null || existing.getSeriesName().isBlank()) {
                existing.setSeriesName(seriesName);
                changed = true;
            }
            if (existing.getMatchNumber() == null || existing.getMatchNumber().isBlank()) {
                existing.setMatchNumber(matchNumber);
                changed = true;
            }
            if (existing.getScheduledAt() == null) {
                existing.setScheduledAt(scheduledAt);
                changed = true;
            }
            if (changed) matchRepository.save(existing);
            return false;
        }
        MatchEntity m = new MatchEntity();
        m.setId(id);
        m.setTitle(title);
        m.setTeamA(teamA);
        m.setTeamAShort(teamAShort);
        m.setTeamB(teamB);
        m.setTeamBShort(teamBShort);
        m.setVenue(venue);
        m.setFormat(format);
        m.setOversPerInnings(overs);
        m.setStatus(status);
        m.setCurrentRound(1);
        m.setCurrentInnings("COMPLETED".equals(status) ? 2 : 1);
        m.setLastSeq(0L);
        m.setAutoSimulate(autoSim);
        m.setTossNote(tossNote);
        m.setResultNote(resultNote);
        m.setSeriesName(seriesName);
        m.setMatchNumber(matchNumber);
        m.setScheduledAt(scheduledAt);
        m.setUpdatedAt(Instant.now());
        matchRepository.save(m);
        log.info("Seeded match: {} [{}] ({})", id, status, title);
        return true;
    }
}
