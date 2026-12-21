package com.krikbuzz.live.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "balls",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_balls_match_seq", columnNames = {"match_id", "seq"})
        },
        indexes = {
                @Index(name = "idx_balls_match_seq", columnList = "match_id, seq"),
                @Index(name = "idx_balls_match_round_inn", columnList = "match_id, round_number, innings")
        })
public class BallEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(nullable = false)
    private long seq;

    @Column(name = "round_number", nullable = false)
    private int roundNumber = 1;

    @Column(nullable = false)
    private int innings;

    /**
     * 1-based over number (1..oversPerInnings)
     */
    @Column(name = "over_number", nullable = false)
    private int overNumber;

    /**
     * 1..6 for legal balls inside the over; current ball slot for extras
     */
    @Column(name = "ball_in_over", nullable = false)
    private int ballInOver;

    @Column(name = "over_label", nullable = false, length = 16)
    private String overLabel;

    @Column(nullable = false, length = 80)
    private String batter;

    @Column(name = "non_striker", nullable = false, length = 80)
    private String nonStriker;

    @Column(nullable = false, length = 80)
    private String bowler;

    @Column(name = "runs_off_bat", nullable = false)
    private int runsOffBat;

    @Column(name = "extra_runs", nullable = false)
    private int extraRuns;

    @Column(name = "extra_type", length = 20)
    private String extraType; // null, WIDE, NO_BALL, BYE, LEG_BYE

    @Column(name = "total_runs", nullable = false)
    private int totalRuns;

    @Column(name = "is_legal", nullable = false)
    private boolean legal;

    @Column(name = "is_wicket", nullable = false)
    private boolean wicket;

    @Column(name = "wicket_type", length = 32)
    private String wicketType;

    @Column(name = "dismissed_batter", length = 80)
    private String dismissedBatter;

    @Column(name = "score_after_runs", nullable = false)
    private int scoreAfterRuns;

    @Column(name = "score_after_wickets", nullable = false)
    private int scoreAfterWickets;

    @Column(name = "overs_after", nullable = false, length = 16)
    private String oversAfter;

    @Column(length = 500)
    private String commentary;

    @Column(name = "commentary_source", length = 32)
    private String commentarySource = "template";

    @Column(name = "event_tag", nullable = false, length = 16)
    private String eventTag; // 0, 1, 2, 3, 4, 6, W, wd, nb, b, lb

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public BallEntity() {
    }

    public Long getId() { return id; }
    public String getMatchId() { return matchId; }
    public void setMatchId(String matchId) { this.matchId = matchId; }
    public long getSeq() { return seq; }
    public void setSeq(long seq) { this.seq = seq; }
    public int getRoundNumber() { return roundNumber; }
    public void setRoundNumber(int roundNumber) { this.roundNumber = roundNumber; }
    public int getInnings() { return innings; }
    public void setInnings(int innings) { this.innings = innings; }
    public int getOverNumber() { return overNumber; }
    public void setOverNumber(int overNumber) { this.overNumber = overNumber; }
    public int getBallInOver() { return ballInOver; }
    public void setBallInOver(int ballInOver) { this.ballInOver = ballInOver; }
    public String getOverLabel() { return overLabel; }
    public void setOverLabel(String overLabel) { this.overLabel = overLabel; }
    public String getBatter() { return batter; }
    public void setBatter(String batter) { this.batter = batter; }
    public String getNonStriker() { return nonStriker; }
    public void setNonStriker(String nonStriker) { this.nonStriker = nonStriker; }
    public String getBowler() { return bowler; }
    public void setBowler(String bowler) { this.bowler = bowler; }
    public int getRunsOffBat() { return runsOffBat; }
    public void setRunsOffBat(int runsOffBat) { this.runsOffBat = runsOffBat; }
    public int getExtraRuns() { return extraRuns; }
    public void setExtraRuns(int extraRuns) { this.extraRuns = extraRuns; }
    public String getExtraType() { return extraType; }
    public void setExtraType(String extraType) { this.extraType = extraType; }
    public int getTotalRuns() { return totalRuns; }
    public void setTotalRuns(int totalRuns) { this.totalRuns = totalRuns; }
    public boolean isLegal() { return legal; }
    public void setLegal(boolean legal) { this.legal = legal; }
    public boolean isWicket() { return wicket; }
    public void setWicket(boolean wicket) { this.wicket = wicket; }
    public String getWicketType() { return wicketType; }
    public void setWicketType(String wicketType) { this.wicketType = wicketType; }
    public String getDismissedBatter() { return dismissedBatter; }
    public void setDismissedBatter(String dismissedBatter) { this.dismissedBatter = dismissedBatter; }
    public int getScoreAfterRuns() { return scoreAfterRuns; }
    public void setScoreAfterRuns(int scoreAfterRuns) { this.scoreAfterRuns = scoreAfterRuns; }
    public int getScoreAfterWickets() { return scoreAfterWickets; }
    public void setScoreAfterWickets(int scoreAfterWickets) { this.scoreAfterWickets = scoreAfterWickets; }
    public String getOversAfter() { return oversAfter; }
    public void setOversAfter(String oversAfter) { this.oversAfter = oversAfter; }
    public String getCommentary() { return commentary; }
    public void setCommentary(String commentary) { this.commentary = commentary; }
    public String getCommentarySource() { return commentarySource; }
    public void setCommentarySource(String commentarySource) { this.commentarySource = commentarySource; }
    public String getEventTag() { return eventTag; }
    public void setEventTag(String eventTag) { this.eventTag = eventTag; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
