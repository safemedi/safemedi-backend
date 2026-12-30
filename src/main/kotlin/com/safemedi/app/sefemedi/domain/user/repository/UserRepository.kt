package com.safemedi.app.sefemedi.domain.user.repository

import com.safemedi.app.sefemedi.domain.user.entity.SocialProvider
import com.safemedi.app.sefemedi.domain.user.entity.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import jakarta.persistence.LockModeType
import java.time.LocalDateTime

interface UserRepository : JpaRepository<User, Long> {

    @Query(
        """
        select u
        from User u
        where u.id = :userId
          and u.deletedAt is null
        """
    )
    fun findActiveById(
        @Param("userId") userId: Long,
    ): User?

    //잠금을 걸기때문에 새로운 함수 만들어서 사용

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select u
        from User u
        where u.id = :userId
          and u.deletedAt is null
        """
    )
    fun findActiveByIdForUpdate(
        @Param("userId") userId: Long,
    ): User?


    fun findBySocialProviderAndSocialId(
        socialProvider: SocialProvider,
        socialId: String,
    ): User?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.socialProvider = :socialProvider and u.socialId = :socialId")
    fun findBySocialIdentityForUpdate(
        @Param("socialProvider") socialProvider: SocialProvider,
        @Param("socialId") socialId: String,
    ): User?

    @Modifying
    @Query(
        """
        INSERT INTO `user` (social_provider, social_id, nickname, is_tutorial_completed, created_at, updated_at)
        VALUES (:socialProvider, :socialId, :nickname, FALSE, :now, :now)
        ON DUPLICATE KEY UPDATE id = id
        """,
        nativeQuery = true,
    )
    fun insertSocialIdentityIfAbsent(
        @Param("socialProvider") socialProvider: String,
        @Param("socialId") socialId: String,
        @Param("nickname") nickname: String,
        @Param("now") now: LocalDateTime,
    )

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :userId")
    fun findByIdForUpdate(@Param("userId") userId: Long): User?
}
