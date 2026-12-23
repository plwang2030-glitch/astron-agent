-- AI radar: items collected from the source catalog, what each user has already been shown, the
-- user's notebook (first-hand notes, one-line clues, topic library), daily / weekly briefings and the
-- per-user subscription.
CREATE TABLE IF NOT EXISTS `ai_radar_item` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `source_id` varchar(64) NOT NULL,
  `source_name` varchar(128) NOT NULL,
  `tier` varchar(8) NOT NULL COMMENT 'SECOND (raw material) / THIRD (media)',
  `category` varchar(16) NOT NULL COMMENT 'PAPER / OPEN_SOURCE / OFFICIAL / ENGINEERING / NEWSLETTER / MEDIA / ENTERPRISE / CUSTOM',
  `owner_uid` varchar(128) DEFAULT NULL COMMENT 'Set for items of a user-added feed',
  `url` varchar(1024) NOT NULL,
  `url_hash` char(64) NOT NULL,
  `title` varchar(500) NOT NULL,
  `summary` text,
  `author` varchar(255) DEFAULT NULL,
  `lang` varchar(8) DEFAULT NULL,
  `metrics` varchar(1000) DEFAULT NULL COMMENT 'JSON: upvotes, stars, starsToday, likes, downloads',
  `published_at` datetime DEFAULT NULL,
  `fetched_at` datetime NOT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_radar_item_url` (`url_hash`),
  KEY `idx_ai_radar_item_time` (`published_at`),
  KEY `idx_ai_radar_item_source` (`source_id`,`published_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI radar collected items';

CREATE TABLE IF NOT EXISTS `ai_radar_seen` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `uid` varchar(128) NOT NULL,
  `item_id` bigint NOT NULL,
  `brief_date` date NOT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_radar_seen` (`uid`,`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Items already used in a briefing of the user';

CREATE TABLE IF NOT EXISTS `ai_radar_note` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `uid` varchar(128) NOT NULL,
  `kind` varchar(16) NOT NULL COMMENT 'FIRST_HAND / CLUE / TOPIC',
  `origin` varchar(16) DEFAULT NULL COMMENT 'First-hand origin: WORK / SALES / PEER / VENDOR / HIRING / OTHER',
  `content` varchar(2000) NOT NULL,
  `audience` varchar(255) DEFAULT NULL COMMENT '这条能讲给谁听',
  `problem` varchar(500) DEFAULT NULL COMMENT '解决他什么问题',
  `column_name` varchar(64) DEFAULT NULL COMMENT '栏目',
  `tier` varchar(8) DEFAULT NULL,
  `source_url` varchar(1024) DEFAULT NULL,
  `item_id` bigint DEFAULT NULL,
  `parent_id` bigint DEFAULT NULL COMMENT 'Topic: the clue it came from',
  `status` varchar(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / USED / DROPPED',
  `week_key` varchar(10) NOT NULL COMMENT 'ISO week, e.g. 2026-W50',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_ai_radar_note_uid` (`uid`,`kind`,`week_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI radar notebook: first-hand notes, clues and topics';

CREATE TABLE IF NOT EXISTS `ai_radar_briefing` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `uid` varchar(128) NOT NULL,
  `brief_date` date NOT NULL,
  `brief_type` varchar(8) NOT NULL COMMENT 'DAILY / WEEKLY',
  `trigger_type` varchar(8) NOT NULL COMMENT 'AUTO / MANUAL / AGENT',
  `bot_id` int DEFAULT NULL,
  `status` varchar(8) NOT NULL COMMENT 'RUNNING / DONE / FAILED',
  `content` mediumtext,
  `page_key` varchar(512) DEFAULT NULL,
  `page_url` varchar(1024) DEFAULT NULL,
  `item_count` int DEFAULT NULL,
  `error` varchar(1000) DEFAULT NULL,
  `cost_ms` int DEFAULT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_ai_radar_briefing_uid` (`uid`,`brief_type`,`brief_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI radar daily and weekly briefings';

CREATE TABLE IF NOT EXISTS `ai_radar_subscription` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `uid` varchar(128) NOT NULL,
  `bot_id` int DEFAULT NULL COMMENT 'Agent that writes the scheduled briefings',
  `daily_enabled` tinyint NOT NULL DEFAULT 1,
  `weekly_enabled` tinyint NOT NULL DEFAULT 1,
  `profile` varchar(1000) DEFAULT NULL COMMENT 'Who the readers are and what the blogger covers',
  `focus` varchar(500) DEFAULT NULL COMMENT 'Topics to prioritise',
  `custom_sources` text COMMENT 'JSON array of user-added RSS feeds',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ai_radar_subscription_uid` (`uid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI radar per-user settings';
