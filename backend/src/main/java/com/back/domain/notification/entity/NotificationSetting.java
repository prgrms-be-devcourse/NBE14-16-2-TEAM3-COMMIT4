package com.back.domain.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 회원 한 명의 알림 설정. 가입할 때 하나 만든다. */
@Getter
@Entity
@Table(name = "notification_settings")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationSetting {

    @Id
    @Column(name = "user_id")
    private Long userId;

    /** 웹 알림. 끄면 모든 알림을 받지 않는다. */
    @Column(name = "web_enabled", nullable = false)
    private boolean webEnabled;

    /** 추천 공고 알림. 처음 값은 가입할 때 고른 [선택] 약관 값이다. */
    @Column(name = "recommend_enabled", nullable = false)
    private boolean recommendEnabled;

    private NotificationSetting(long userId, boolean webEnabled, boolean recommendEnabled) {
        this.userId = userId;
        this.webEnabled = webEnabled;
        this.recommendEnabled = recommendEnabled;
    }

    /** 가입할 때의 처음 값. 웹 알림은 켜고, 추천 알림은 선택 약관 값을 따른다. */
    public static NotificationSetting initial(long userId, boolean recommendAgreed) {
        return new NotificationSetting(userId, true, recommendAgreed);
    }

    public void change(boolean webEnabled, boolean recommendEnabled) {
        this.webEnabled = webEnabled;
        this.recommendEnabled = recommendEnabled;
    }
}
