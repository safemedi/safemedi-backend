package com.safemedi.app.sefemedi.domain.user.entity

import com.safemedi.app.sefemedi.global.entity.BaseTimeEntity
import jakarta.persistence.*
import java.time.LocalDateTime

@Entity
@Table(
    name = "user",
    uniqueConstraints = [UniqueConstraint(name = "uk_user_social_identity", columnNames = ["social_provider", "social_id"])],
)
class User(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(length = 50)
    var nickname: String? = null,

    socialProvider: SocialProvider? = null,

    socialId: String? = null,

    @Column(name = "invite_code", length = 20)
    var inviteCode: String? = null,

    @Column(name = "is_tutorial_completed")
    var isTutorialCompleted: Boolean = false,

    @Suppress("SqlResolve", "JpaDataSourceORMInspection")
    @Column(name = "deleted_at")
    var deletedAt: LocalDateTime? = null
) : BaseTimeEntity() {
    @Enumerated(EnumType.STRING)
    @Column(name = "social_provider")
    var socialProvider: SocialProvider? = socialProvider
        private set

    @Column(name = "social_id")
    var socialId: String? = socialId
        private set

    @Column(name = "apple_refresh_token", columnDefinition = "TEXT")
    var encryptedAppleRefreshToken: String? = null
        private set

    fun saveAppleRefreshToken(encryptedToken: String) {
        // 사용자당 Apple 연결은 하나이므로 탈퇴 시 이 토큰으로 연결을 해제한다.
        encryptedAppleRefreshToken = encryptedToken
    }

    fun recordSocialProvider(provider: SocialProvider) {
        if (socialProvider == SocialProvider.LEGACY) {
            socialProvider = provider
        }
    }

    fun withdraw(withdrawnAt: LocalDateTime) {
        if (socialProvider == SocialProvider.GOOGLE) socialId = null
        nickname = null
        inviteCode = null
        isTutorialCompleted = false
        encryptedAppleRefreshToken = null
        deletedAt = withdrawnAt
    }

    fun reactivate() {
        deletedAt = null
        isTutorialCompleted = false
    }
}
