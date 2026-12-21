package com.krikbuzz.live.repository;

import com.krikbuzz.live.model.PredictionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PredictionRepository extends JpaRepository<PredictionEntity, Long> {

    Optional<PredictionEntity> findByMatchIdAndRoundNumberAndUserIdAndInningsAndOverNumber(
            String matchId, int roundNumber, Long userId, int innings, int overNumber);

    List<PredictionEntity> findByMatchIdAndRoundNumberAndInningsAndOverNumberAndScoredFalse(
            String matchId, int roundNumber, int innings, int overNumber);

    List<PredictionEntity> findByMatchIdAndRoundNumberOrderByCreatedAtDesc(String matchId, int roundNumber);

    List<PredictionEntity> findByMatchIdAndRoundNumberAndUserIdOrderByInningsAscOverNumberAsc(
            String matchId, int roundNumber, Long userId);

    List<PredictionEntity> findByMatchIdOrderByCreatedAtDesc(String matchId);
}
