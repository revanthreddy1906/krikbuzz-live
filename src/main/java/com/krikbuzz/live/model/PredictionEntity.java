package com.krikbuzz.live.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "predictions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_predictions_unique_fan_over",
                        columnNames = {"match_id", "round_number", "user_id", "innings", "over_number"}
                )
        },
        indexes = {
                @Index(name = "idx_predictions_match_round", columnList = "match_id, round_number"),
                @Index(name = "idx_predictions_scoring", columnList = "match_id, round_number, innings, over_number, scored")
        })
public class PredictionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "round_number", nullable = false)
    private int roundNumber = 1;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "user_name", nullable = false, length = 120)
    private String userName;

    @Column(nullable = false)
    private int innings;

    @Column(name = "over_number", nullable = false)
    private int overNumber;

    @Column(nullable = false, length = 8)
    private String bucket; // "0-5", "6-10", "11+"

    @Column(nullable = false)
    private boolean scored = false;

    @Column(name = "actual_runs")
    private Integer actualRuns;

    @Column(name = "actual_bucket", length = 8)
    private String actualBucket;

    @Column(nullable = false)
    private int points = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public PredictionEntity() {
    }

    public Long getId() { return id; }
    public String getMatchId() { return matchId; }
    public void setMatchId(String matchId) { this.matchId = matchId; }
    public int getRoundNumber() { return roundNumber; }
    public void setRoundNumber(int roundNumber) { this.roundNumber = roundNumber; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public int getInnings() { return innings; }
    public void setInnings(int innings) { this.innings = innings; }
    public int getOverNumber() { return overNumber; }
    public void setOverNumber(int overNumber) { this.overNumber = overNumber; }
    public String getBucket() { return bucket; }
    public void setBucket(String bucket) { this.bucket = bucket; }
    public boolean isScored() { return scored; }
    public void setScored(boolean scored) { this.scored = scored; }
    public Integer getActualRuns() { return actualRuns; }
    public void setActualRuns(Integer actualRuns) { this.actualRuns = actualRuns; }
    public String getActualBucket() { return actualBucket; }
    public void setActualBucket(String actualBucket) { this.actualBucket = actualBucket; }
    public int getPoints() { return points; }
    public void setPoints(int points) { this.points = points; }
    public Instant getCreatedAt() { return createdAt; }
}
