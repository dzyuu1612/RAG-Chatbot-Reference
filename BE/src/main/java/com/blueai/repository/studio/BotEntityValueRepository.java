package com.blueai.repository.studio;

import com.blueai.model.studio.BotEntityValue;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BotEntityValueRepository extends JpaRepository<BotEntityValue, String> {
    List<BotEntityValue> findByEntity_Bot_IdOrderByEntity_NameAscCanonicalValueAsc(String botId);
    void deleteByEntity_Bot_Id(String botId);
}
