package com.safemedi.app.sefemedi.domain.auth.repository

import com.safemedi.app.sefemedi.domain.auth.entity.UserSocialAccount
import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface UserSocialAccountRepository : JpaRepository<UserSocialAccount, Long> {

    @Query("select a.userId from UserSocialAccount a where a.provider = :provider and a.providerSubject = :subject")
    fun findOwnerId(@Param("provider") provider: SocialProvider, @Param("subject") subject: String): Long?

    // 같은 소셜 계정의 가입과 연결을 직렬화한다. 소유자 지정은 이 트랜잭션에서 완료한다.
    @Modifying
    @Query(
        """
        INSERT INTO user_social_account (provider, provider_subject)
        VALUES (:provider, :subject)
        ON DUPLICATE KEY UPDATE id = id
        """,
        nativeQuery = true,
    )
    fun reserveIdentity(@Param("provider") provider: String, @Param("subject") subject: String)

    fun findByProviderAndProviderSubject(provider: SocialProvider, providerSubject: String): UserSocialAccount?

    fun existsByUserIdAndProvider(userId: Long, provider: SocialProvider): Boolean

    @Modifying
    @Query("delete from UserSocialAccount account where account.userId = :userId and account.provider = :provider")
    fun deleteConnection(@Param("userId") userId: Long, @Param("provider") provider: SocialProvider)

    fun findAllByUserIdOrderByProvider(userId: Long): List<UserSocialAccount>
}
