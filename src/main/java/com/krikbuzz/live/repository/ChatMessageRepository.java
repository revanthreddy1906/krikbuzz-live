package com.krikbuzz.live.repository;

import com.krikbuzz.live.model.ChatMessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, Long> {
    List<ChatMessageEntity> findTop100ByMatchIdOrderByCreatedAtDesc(String matchId);
}
