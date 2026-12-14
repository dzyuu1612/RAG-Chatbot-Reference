package com.blueai.studio.repository;

import com.blueai.studio.model.BotTurn;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BotTurnRepository extends JpaRepository<BotTurn, String> {
    Optional<BotTurn> findBySession_IdAndRequestId(String sessionId, String requestId);

    List<BotTurn> findBySession_IdOrderByCreatedAtAscIdAsc(String sessionId);

    List<BotTurn> findBySession_IdInOrderByCreatedAtAscIdAsc(Collection<String> sessionIds);

    @Modifying
    @Query("delete from BotTurn turn where turn.session.id in :sessionIds")
    int deleteBySessionIdIn(@Param("sessionIds") Collection<String> sessionIds);

    @Modifying
    @Query("delete from BotTurn turn where turn.session.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);
}
