package com.krikbuzz.live.repository;

import com.krikbuzz.live.model.InningsSummaryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface InningsSummaryRepository extends JpaRepository<InningsSummaryEntity, Long> {
    List<InningsSummaryEntity> findByMatchIdAndRoundNumberOrderByInningsAsc(String matchId, int roundNumber);
    Optional<InningsSummaryEntity> findByMatchIdAndRoundNumberAndInnings(String matchId, int roundNumber, int innings);
}
