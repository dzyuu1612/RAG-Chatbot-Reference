package com.blueai.studio.repository;

import com.blueai.studio.model.BotSession;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface BotSessionRepository extends JpaRepository<BotSession, String> {

    List<BotSession> findByBot_IdOrderByUpdatedAtDescIdDesc(String botId, Pageable pageable);

    Optional<BotSession> findByIdAndBot_Id(String id, String botId);

    @Query("select session.id from BotSession session where session.expiresAt < :cutoff order by session.expiresAt asc")
    List<String> findExpiredIdsBefore(@Param("cutoff") Instant cutoff, Pageable pageable);

    @Modifying
    @Query("delete from BotSession session where session.id in :ids")
    int deleteByIdIn(@Param("ids") Collection<String> ids);

    @Modifying
    @Query("delete from BotSession session where session.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);
}
