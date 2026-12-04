package com.blueai.repository.studio;

import com.blueai.model.studio.BotEntityDefinition;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BotEntityDefinitionRepository extends JpaRepository<BotEntityDefinition, String> {
    List<BotEntityDefinition> findByBot_IdOrderByNameAsc(String botId);
    void deleteByBot_Id(String botId);
}
