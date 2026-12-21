package com.krikbuzz.live.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "innings_summaries",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_summary_match_round_inn", columnNames = {"match_id", "round_number", "innings"})
        })
public class InningsSummaryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "round_number", nullable = false)
    private int roundNumber;

    @Column(nullable = false)
    private int innings;

    @Column(name = "batting_team", nullable = false, length = 80)
    private String battingTeam;

    @Column(name = "total_runs", nullable = false)
    private int totalRuns;

    @Column(name = "total_wickets", nullable = false)
    private int totalWickets;

    @Column(name = "overs_text", nullable = false, length = 16)
    private String oversText;

    @Column(name = "highlight_1", nullable = false, length = 400)
    private String highlight1;

    @Column(name = "highlight_2", nullable = false, length = 400)
    private String highlight2;

    @Column(name = "highlight_3", nullable = false, length = 400)
    private String highlight3;

    @Column(nullable = false, length = 32)
    private String source = "grounded-fallback";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public InningsSummaryEntity() {
    }

    public Long getId() { return id; }
    public String getMatchId() { return matchId; }
    public void setMatchId(String matchId) { this.matchId = matchId; }
    public int getRoundNumber() { return roundNumber; }
    public void setRoundNumber(int roundNumber) { this.roundNumber = roundNumber; }
    public int getInnings() { return innings; }
    public void setInnings(int innings) { this.innings = innings; }
    public String getBattingTeam() { return battingTeam; }
    public void setBattingTeam(String battingTeam) { this.battingTeam = battingTeam; }
    public int getTotalRuns() { return totalRuns; }
    public void setTotalRuns(int totalRuns) { this.totalRuns = totalRuns; }
    public int getTotalWickets() { return totalWickets; }
    public void setTotalWickets(int totalWickets) { this.totalWickets = totalWickets; }
    public String getOversText() { return oversText; }
    public void setOversText(String oversText) { this.oversText = oversText; }
    public String getHighlight1() { return highlight1; }
    public void setHighlight1(String highlight1) { this.highlight1 = highlight1; }
    public String getHighlight2() { return highlight2; }
    public void setHighlight2(String highlight2) { this.highlight2 = highlight2; }
    public String getHighlight3() { return highlight3; }
    public void setHighlight3(String highlight3) { this.highlight3 = highlight3; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public Instant getCreatedAt() { return createdAt; }
}
