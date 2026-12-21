package com.krikbuzz.live.repository;

import com.krikbuzz.live.model.MatchEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MatchRepository extends JpaRepository<MatchEntity, String> {
    List<MatchEntity> findAllByOrderByIdAsc();
}
