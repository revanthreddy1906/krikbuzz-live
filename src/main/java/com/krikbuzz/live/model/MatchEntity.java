package com.krikbuzz.live.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "matches")
public class MatchEntity {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(name = "team_a", nullable = false, length = 80)
    private String teamA;

    @Column(name = "team_a_short", nullable = false, length = 12)
    private String teamAShort;

    @Column(name = "team_b", nullable = false, length = 80)
    private String teamB;

    @Column(name = "team_b_short", nullable = false, length = 12)
    private String teamBShort;

    @Column(nullable = false, length = 160)
    private String venue;

    @Column(nullable = false, length = 20)
    private String format = "T20";

    @Column(name = "overs_per_innings", nullable = false)
    private int oversPerInnings = 20;

    @Column(nullable = false, length = 24)
    private String status = "LIVE";

    @Column(name = "current_round", nullable = false)
    private int currentRound = 1;

    @Column(name = "current_innings", nullable = false)
    private int currentInnings = 1;

    @Column(name = "last_seq", nullable = false)
    private long lastSeq = 0L;

    @Column(name = "auto_simulate", nullable = false)
    private boolean autoSimulate = false;

    @Column(name = "toss_note", length = 200)
    private String tossNote;

    @Column(name = "result_note", length = 240)
    private String resultNote;

    @Column(name = "series_name", length = 140)
    private String seriesName;

    @Column(name = "match_number", length = 40)
    private String matchNumber;

    @Column(name = "scheduled_at")
    private Instant scheduledAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public MatchEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getTeamA() { return teamA; }
    public void setTeamA(String teamA) { this.teamA = teamA; }
    public String getTeamAShort() { return teamAShort; }
    public void setTeamAShort(String teamAShort) { this.teamAShort = teamAShort; }
    public String getTeamB() { return teamB; }
    public void setTeamB(String teamB) { this.teamB = teamB; }
    public String getTeamBShort() { return teamBShort; }
    public void setTeamBShort(String teamBShort) { this.teamBShort = teamBShort; }
    public String getVenue() { return venue; }
    public void setVenue(String venue) { this.venue = venue; }
    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }
    public int getOversPerInnings() { return oversPerInnings; }
    public void setOversPerInnings(int oversPerInnings) { this.oversPerInnings = oversPerInnings; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getCurrentRound() { return currentRound; }
    public void setCurrentRound(int currentRound) { this.currentRound = currentRound; }
    public int getCurrentInnings() { return currentInnings; }
    public void setCurrentInnings(int currentInnings) { this.currentInnings = currentInnings; }
    public long getLastSeq() { return lastSeq; }
    public void setLastSeq(long lastSeq) { this.lastSeq = lastSeq; }
    public boolean isAutoSimulate() { return autoSimulate; }
    public void setAutoSimulate(boolean autoSimulate) { this.autoSimulate = autoSimulate; }
    public String getTossNote() { return tossNote; }
    public void setTossNote(String tossNote) { this.tossNote = tossNote; }
    public String getResultNote() { return resultNote; }
    public void setResultNote(String resultNote) { this.resultNote = resultNote; }
    public String getSeriesName() { return seriesName; }
    public void setSeriesName(String seriesName) { this.seriesName = seriesName; }
    public String getMatchNumber() { return matchNumber; }
    public void setMatchNumber(String matchNumber) { this.matchNumber = matchNumber; }
    public Instant getScheduledAt() { return scheduledAt; }
    public void setScheduledAt(Instant scheduledAt) { this.scheduledAt = scheduledAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
