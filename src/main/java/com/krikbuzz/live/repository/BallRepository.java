package com.krikbuzz.live.repository;

import com.krikbuzz.live.model.BallEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface BallRepository extends JpaRepository<BallEntity, Long> {

    List<BallEntity> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(String matchId, long since);

    List<BallEntity> findByMatchIdAndRoundNumberOrderBySeqAsc(String matchId, int roundNumber);

    List<BallEntity> findByMatchIdAndRoundNumberAndInningsOrderBySeqAsc(String matchId, int roundNumber, int innings);

    List<BallEntity> findByMatchIdAndRoundNumberAndInningsAndOverNumberOrderBySeqAsc(
            String matchId, int roundNumber, int innings, int overNumber);

    Optional<BallEntity> findByMatchIdAndSeq(String matchId, long seq);

    Optional<BallEntity> findTopByMatchIdOrderBySeqDesc(String matchId);

    @Query("SELECT COALESCE(MAX(b.seq), 0) FROM BallEntity b WHERE b.matchId = :matchId")
    long findMaxSeqByMatchId(@Param("matchId") String matchId);

    long countByMatchIdAndRoundNumberAndInningsAndLegalTrue(String matchId, int roundNumber, int innings);

    @Modifying
    @Transactional
    @Query("DELETE FROM BallEntity b WHERE b.matchId = :matchId AND b.roundNumber < :minRound")
    int deleteOldRounds(@Param("matchId") String matchId, @Param("minRound") int minRound);
}
