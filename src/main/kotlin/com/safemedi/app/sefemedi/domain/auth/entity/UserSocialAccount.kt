package com.safemedi.app.sefemedi.domain.auth.entity

import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

@Entity
@Table(
    name = "user_social_account",
    uniqueConstraints = [
        UniqueConstraint(name = "uk_social_account_identity", columnNames = ["provider", "provider_subject"]),
        UniqueConstraint(name = "uk_social_account_user_provider", columnNames = ["user_id", "provider"]),
    ],
)
class UserSocialAccount(
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val provider: SocialProvider,

    @Column(name = "provider_subject", nullable = false)
    val providerSubject: String,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

    @Column(name = "user_id")
    var userId: Long? = null
        private set

    fun assignTo(userId: Long) {
        check(this.userId == null)
        this.userId = userId
    }
}
