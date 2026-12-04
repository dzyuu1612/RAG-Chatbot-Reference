package com.blueai.repository.studio;

import com.blueai.model.studio.BotIntent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BotIntentRepository extends JpaRepository<BotIntent, String> {
    List<BotIntent> findByBot_IdOrderByNameAsc(String botId);
    void deleteByBot_Id(String botId);
}
