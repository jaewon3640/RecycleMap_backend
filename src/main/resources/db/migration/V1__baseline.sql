-- ============================================================
--  V1 baseline — 현재 엔티티 그대로의 스키마 (Flyway 도입 전 상태)
--
--  만든 방법: 빈 스키마에 ddl-auto=create 로 Hibernate 6.6 이 한 번 생성 →
--            MySQL 8.0 mysqldump --no-data 결과를 그대로 옮김 (컬럼 순서·FK 이름 포함).
--  기존 DB(EC2): baseline-on-migrate 로 version 1 로 baseline 되어 이 파일은 실행되지 않는다.
--  빈 DB(로컬/테스트): 이 파일이 스키마를 만든다.
--  이 파일은 절대 수정하지 말 것 — 스키마 변경은 V2__... 로 추가한다.
-- ============================================================

SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE `board` (
  `board_id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `update_at` datetime(6) NOT NULL,
  `user_id` bigint DEFAULT NULL,
  `content` varchar(255) DEFAULT NULL,
  `title` varchar(255) DEFAULT NULL,
  `status` enum('ANSWERED','WAITING') DEFAULT NULL,
  PRIMARY KEY (`board_id`),
  KEY `idx_board_user_created` (`user_id`,`created_at` DESC),
  KEY `idx_board_created` (`created_at` DESC),
  CONSTRAINT `FKfyf1fchnby6hndhlfaidier1r` FOREIGN KEY (`user_id`) REFERENCES `user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `board_reply` (
  `board_id` bigint DEFAULT NULL,
  `board_reply_id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) DEFAULT NULL,
  `update_at` datetime(6) DEFAULT NULL,
  `author_name` varchar(255) DEFAULT NULL,
  `reply_content` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`board_reply_id`),
  KEY `FKr1lvvxwqtol2ng5hydob4x108` (`board_id`),
  CONSTRAINT `FKr1lvvxwqtol2ng5hydob4x108` FOREIGN KEY (`board_id`) REFERENCES `board` (`board_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `disposal_schedule` (
  `region_id` bigint DEFAULT NULL,
  `schedule_id` bigint NOT NULL AUTO_INCREMENT,
  `disposal_day` varchar(255) NOT NULL,
  `disposal_time` varchar(255) DEFAULT NULL,
  `category` enum('ETC','FOOD','GENERAL','GLASS','PAPER','PLASTIC','STEEL','STYROFOAM','WRAP') DEFAULT NULL,
  PRIMARY KEY (`schedule_id`),
  UNIQUE KEY `uk_region_category` (`region_id`,`category`),
  CONSTRAINT `FKb30jxrstmqf14q6phhl9aa7nh` FOREIGN KEY (`region_id`) REFERENCES `region` (`region_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `feedback` (
  `created_at` datetime(6) NOT NULL,
  `detail_id` bigint DEFAULT NULL,
  `feedback_id` bigint NOT NULL,
  `user_id` bigint DEFAULT NULL,
  `content` varchar(1000) NOT NULL,
  `feedback_status` enum('ANSWERED','WAITING') DEFAULT NULL,
  `feedback_type` enum('CLASSIFICATION_ERROR','CONTENT_ERROR','ETC','MISSING_INFO','SCHEDULE_ERROR') DEFAULT NULL,
  PRIMARY KEY (`feedback_id`),
  KEY `idx_feedback_user_created` (`user_id`,`created_at` DESC),
  KEY `idx_feedback_detail_created` (`detail_id`,`created_at` DESC),
  KEY `idx_feedback_created` (`created_at` DESC),
  CONSTRAINT `FK5qokp4523jnovg9v7banwd9bo` FOREIGN KEY (`detail_id`) REFERENCES `trash_detail` (`detail_id`),
  CONSTRAINT `FK7k33yw505d347mw3avr93akao` FOREIGN KEY (`user_id`) REFERENCES `user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `feedback_reply` (
  `created_at` datetime(6) DEFAULT NULL,
  `feedback_id` bigint DEFAULT NULL,
  `feedbackreply_id` bigint NOT NULL,
  `update_at` datetime(6) DEFAULT NULL,
  `author_name` varchar(255) DEFAULT NULL,
  `reply_content` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`feedbackreply_id`),
  KEY `FKbpnhh37vewd38yycdhyde7j66` (`feedback_id`),
  CONSTRAINT `FKbpnhh37vewd38yycdhyde7j66` FOREIGN KEY (`feedback_id`) REFERENCES `feedback` (`feedback_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Feedback / FeedbackReply 의 @GeneratedValue(AUTO) → Hibernate 6 가 MySQL 에서 쓰는 테이블 시퀀스.
-- Hibernate 가 생성 시 넣는 초기값(1)도 그대로 넣는다.
CREATE TABLE `feedback_reply_seq` (
  `next_val` bigint DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
INSERT INTO `feedback_reply_seq` VALUES (1);

CREATE TABLE `feedback_seq` (
  `next_val` bigint DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
INSERT INTO `feedback_seq` VALUES (1);

CREATE TABLE `region` (
  `region_id` bigint NOT NULL AUTO_INCREMENT,
  `city` varchar(50) NOT NULL,
  `district` varchar(50) DEFAULT NULL,
  `dong` varchar(50) DEFAULT NULL,
  PRIMARY KEY (`region_id`),
  UNIQUE KEY `uk_region` (`city`,`district`,`dong`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `trash_detail` (
  `detail_id` bigint NOT NULL AUTO_INCREMENT,
  `region_id` bigint DEFAULT NULL,
  `caution` varchar(255) DEFAULT NULL,
  `disposal_method` varchar(255) DEFAULT NULL,
  `item_name` varchar(255) DEFAULT NULL,
  `pre_treatment` varchar(255) DEFAULT NULL,
  `category` enum('ETC','FOOD','GENERAL','GLASS','PAPER','PLASTIC','STEEL','STYROFOAM','WRAP') DEFAULT NULL,
  PRIMARY KEY (`detail_id`),
  UNIQUE KEY `uk_region_category` (`region_id`,`category`),
  KEY `idx_trash_region_item` (`region_id`,`item_name`),
  CONSTRAINT `FKbdmh6j4648ilk142kxbbv7329` FOREIGN KEY (`region_id`) REFERENCES `region` (`region_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `user` (
  `created_at` datetime(6) NOT NULL,
  `region_id` bigint DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  `user_id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) DEFAULT NULL,
  `email` varchar(100) NOT NULL,
  `password_hash` varchar(255) NOT NULL,
  `role` enum('ADMIN','USER') NOT NULL,
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_users_email` (`email`),
  KEY `FKt4enlxyfjstamura4y1p3wtor` (`region_id`),
  CONSTRAINT `FKt4enlxyfjstamura4y1p3wtor` FOREIGN KEY (`region_id`) REFERENCES `region` (`region_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET FOREIGN_KEY_CHECKS = 1;
