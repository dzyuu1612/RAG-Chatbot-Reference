package com.blueai.repository.hubcore;

import com.blueai.model.hubcore.BotHubCoreConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface BotHubCoreConfigRepository extends JpaRepository<BotHubCoreConfig, String> {

    Optional<BotHubCoreConfig> findByBotId(String botId);
}
