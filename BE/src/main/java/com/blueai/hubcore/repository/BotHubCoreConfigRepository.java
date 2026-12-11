package com.blueai.hubcore.repository;

import com.blueai.hubcore.model.BotHubCoreConfig;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface BotHubCoreConfigRepository extends JpaRepository<BotHubCoreConfig, String> {

    Optional<BotHubCoreConfig> findByBotId(String botId);
}
