package com.example.gradproj.EduNest.repository.mentorShip;

import com.example.gradproj.EduNest.dto.mentorShipDTOs.response.MentorshipExploreDto;
import com.example.gradproj.EduNest.dto.profile.response.MentorProfileForStudent.MentorProfileMentorshipsDto;
import com.example.gradproj.EduNest.entity.mentorship.MentorShip;
import com.example.gradproj.EduNest.enums.mentorShip.Status;
import com.example.gradproj.EduNest.repository.mentorShip.projections.*;
import com.example.gradproj.EduNest.repository.mentorShip.projections.AdminDashboardCardsProjection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MentorShipRepository extends JpaRepository<MentorShip, Long> {
    boolean existsByPublicId(UUID publicId);
    Optional<MentorShip> findByPublicId(UUID publicId);

    @Query("SELECT m.id FROM MentorShip m WHERE m.publicId = :publicId")
    Optional<Long> findIdByPublicId(@Param("publicId") UUID publicId);

    @Query("SELECT m.publicId FROM MentorShip m WHERE m.id = :id")
    Optional<UUID> findPublicIdById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MentorShip m WHERE m.publicId = :publicId")
    Optional<MentorShip> findForUpdateByPublicId(@Param("publicId") UUID publicId);
    boolean existsById(Long id);
    long countByMentor_Id(Long mentorId);

    /**
     * EB-51 — shared gate lock (L0). Acquired at validation time by every
     * convergence-coin mentorship-axis flow (badge CRUD radial boundary,
     * badge award, mentorship completion) so eligibility checks run while the
     * gate is held and no two mentorship-axis writers can interleave.
     * Does NOT contain L4 (total_points): the ledger row lock is taken last,
     * inside applyDelta's own statement, closing the hierarchy.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ms FROM MentorShip ms WHERE ms.id = :id")
    Optional<MentorShip> findForUpdateById(@Param("id") Long id);

    boolean existsByIdAndMentor_Email(Long id, String email);

    @EntityGraph(attributePaths = {"tags"})
    Page<MentorShip> findAll(Pageable pageable);

    /** P1-15 / EB-22 — public overview: DRAFT mentorships excluded (D-02 (a)). */
    @EntityGraph(attributePaths = {"tags"})
    Page<MentorShip> findAllByStatusNot(Status status, Pageable pageable);

    @EntityGraph(attributePaths = {"tags"})
    Page<MentorShip> findByStatusNotAndMentor_DeletedFalse(Status status, Pageable pageable);

    boolean existsByIdAndMentor_DeletedFalse(Long id);

    @Query("""
    SELECT 
        m.publicId AS id,
        m.title AS title,
        m.rating AS rating,
        COUNT(e.id) AS totalEnroll,
        ROUND(COALESCE(SUM(e.price - e.platformProfit),0), 2) AS revenue,
        m.createdAt AS createdDate,
        m.difficultyLevel AS difficultyLevel,
        m.coverImageUrl AS coverImageUrl,
        m.status AS mentorshipStatus
    FROM MentorShip m
    LEFT JOIN m.enrollments e
    WHERE m.mentor.email = :email
    GROUP BY m.id
""")
    Page<MentorShipListResponse> findMentorMentorships(
            @Param("email") String email,
            Pageable pageable
    );

    @Query("""
    SELECT 
        m.title AS title,
        m.status AS status,
        COUNT(DISTINCT lec.id) AS totalLessons,
        COUNT(DISTINCT q.id) AS totalQuizzes,
        COUNT(DISTINCT t.id) AS totalAssignments,
        COUNT(DISTINCT s.id) AS totalSessions,
        COUNT(DISTINCT p.id) AS totalProjects
    FROM MentorShip m
    LEFT JOIN m.weeks w
    LEFT JOIN w.lectures lec
    LEFT JOIN w.quizzes q
    LEFT JOIN w.tasks t
    LEFT JOIN w.liveSessions s
    LEFT JOIN w.projects p
    WHERE m.id = :mentorshipId
      AND m.mentor.email = :email
    GROUP BY m.title, m.status
""")
    MentorshipStatsResponse getMentorshipStats(
            @Param("mentorshipId") Long mentorshipId,
            @Param("email") String email
    );

    @Query(value = """
        SELECT
            (SELECT COUNT(*) FROM students) AS totalStudents,
            (SELECT COUNT(*) FROM mentors) AS totalMentors,
            (SELECT COUNT(*) FROM mentorship WHERE status = 'ACTIVE') AS activeMentorships,
            (SELECT COUNT(*) FROM mentorship WHERE status = 'COMPLETED') AS completedMentorships,
            (SELECT COALESCE(SUM(price), 0) FROM enrollments) AS totalRevenue
        """, nativeQuery = true)
    AdminDashboardCardsProjection getAdminDashboardCards();

    @Query("""
    SELECT m.publicId AS id, m.title AS name, m.coverImageUrl AS coverImageUrl
    FROM MentorShip m
    WHERE m.mentor.email = :email
""")
    List<MentorMentorshipProjection> findMentorMentorshipsForChatRoom(@Param("email") String email);

    @Query(value = """
    SELECT new com.example.gradproj.EduNest.dto.mentorShipDTOs.response.MentorshipExploreDto(
        m.publicId, m.title, m.subtitle, m.description, m.category,
        CONCAT(m.mentor.firstName, ' ', m.mentor.lastName) as mentorName,
        m.price,
        m.discountPercentage,
        (COALESCE(m.price, 0.0) * (1.0 - COALESCE(m.discountPercentage, 0) / 100.0)),
        m.duration, m.coverImageUrl, m.rating
    )
    FROM MentorShip m
    WHERE m.status = 'ACTIVE'
    AND m.mentor.deleted = false
    AND (
        :hasKeyword = FALSE
        OR LOWER(m.title) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.description) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.subtitle) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.category) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(CONCAT(m.mentor.firstName, ' ', m.mentor.lastName)) LIKE :keywordPattern ESCAPE '\\'
    )
    AND (:hasCategory = FALSE OR LOWER(m.category) = :category)
    AND (:hasMinPrice = FALSE OR (COALESCE(m.price, 0.0) * (1.0 - COALESCE(m.discountPercentage, 0) / 100.0)) >= :minPrice)
    AND (:hasMaxPrice = FALSE OR (COALESCE(m.price, 0.0) * (1.0 - COALESCE(m.discountPercentage, 0) / 100.0)) <= :maxPrice)
""",
    countQuery = """
    SELECT COUNT(m)
    FROM MentorShip m
    WHERE m.status = 'ACTIVE'
    AND m.mentor.deleted = false
    AND (
        :hasKeyword = FALSE
        OR LOWER(m.title) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.description) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.subtitle) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(m.category) LIKE :keywordPattern ESCAPE '\\'
        OR LOWER(CONCAT(m.mentor.firstName, ' ', m.mentor.lastName)) LIKE :keywordPattern ESCAPE '\\'
    )
    AND (:hasCategory = FALSE OR LOWER(m.category) = :category)
    AND (:hasMinPrice = FALSE OR (COALESCE(m.price, 0.0) * (1.0 - COALESCE(m.discountPercentage, 0) / 100.0)) >= :minPrice)
    AND (:hasMaxPrice = FALSE OR (COALESCE(m.price, 0.0) * (1.0 - COALESCE(m.discountPercentage, 0) / 100.0)) <= :maxPrice)
""")
    Page<MentorshipExploreDto> searchMentorShips(
            @Param("hasKeyword") boolean hasKeyword,
            @Param("keywordPattern") String keywordPattern,
            @Param("hasCategory") boolean hasCategory,
            @Param("category") String category,
            @Param("hasMinPrice") boolean hasMinPrice,
            @Param("minPrice") double minPrice,
            @Param("hasMaxPrice") boolean hasMaxPrice,
            @Param("maxPrice") double maxPrice,
            Pageable pageable
    );

    @Query("""
    SELECT DISTINCT m.category FROM MentorShip m WHERE m.status = 'ACTIVE' AND m.mentor.deleted = false
    """)
    List<String> findAllCategories();

    @Query("""
    SELECT t.tag
    FROM Tags t
    WHERE t.mentorShip.id = :mentorshipId
    """)
    List<String> findTagsByMentorshipId(@Param("mentorshipId") Long mentorshipId);

    @Query("""
    SELECT w.content
    FROM WhatWillLearn w
    WHERE w.mentorShip.id = :mentorshipId
    """)
    List<String> findWhatWillLearnByMentorshipId(@Param("mentorshipId") Long mentorshipId);

    @Query(value = """
    SELECT DISTINCT m.category
    FROM mentorship m
    JOIN enrollments e ON e.mentorship_id = m.id
    JOIN students s ON s.student_id = e.student_id
    JOIN users u ON u.id = s.student_id
    WHERE u.email = :email
    """, nativeQuery = true)
    List<String> findCategoriesByStudentEmail(@Param("email") String email);

    @Query(value = """
    SELECT
        CAST(m.public_id AS VARCHAR) AS id,
        m.title AS title,
        m.subtitle AS subtitle,
        m.description AS description,
        m.difficulty_level AS difficultyLevel,
        m.duration AS duration,
        m.price AS price,
        m.discount_percentage AS discountPercentage,
        m.cover_image_url AS coverImageUrl,
        CONCAT(u.first_name, ' ', u.last_name) AS mentorName,
        u.email AS mentorEmail
    FROM mentorship m
    JOIN mentors mentor ON m.mentor_id = mentor.mentor_id
    JOIN users u ON u.id = mentor.mentor_id
    LEFT JOIN enrollments e ON e.mentorship_id = m.id
    WHERE m.status = 'ACTIVE'
      AND u.deleted = false
      AND NOT EXISTS (
        SELECT 1
        FROM enrollments e2
        JOIN students s ON s.student_id = e2.student_id
        JOIN users u2 ON u2.id = s.student_id
        WHERE u2.email = :studentEmail
          AND e2.mentorship_id = m.id
      )
    GROUP BY m.id, m.title, m.subtitle, m.description, m.difficulty_level, 
             m.duration, m.price, m.discount_percentage, m.cover_image_url,
             u.first_name, u.last_name, u.email, m.category, m.rating
    ORDER BY (
        CASE 
            WHEN :hasCategories = true AND LOWER(m.category) IN (:categories) THEN 100
            ELSE 0
        END +
        (COALESCE(m.rating, 0) * 15) +
        (COUNT(DISTINCT e.id) * 0.5)
    ) DESC
    LIMIT 5
    """, nativeQuery = true)
    List<RecommendedMentorshipProjection> findRecommendedMentorships(
            @Param("studentEmail") String studentEmail,
            @Param("categories") List<String> categories,
            @Param("hasCategories") boolean hasCategories
    );

    @Query("""
    SELECT new com.example.gradproj.EduNest.dto.mentorShipDTOs.response.MentorshipExploreDto(
        m.publicId, m.title, m.subtitle, m.description, m.category,
        CONCAT(m.mentor.firstName, ' ', m.mentor.lastName),
        m.price,
        m.discountPercentage,
        m.price * (1.0 - m.discountPercentage / 100.0),
        m.duration, m.coverImageUrl,m.rating
    )
    FROM MentorShip m
    WHERE m.mentor.email = :mentorEmail
    AND m.status = 'ACTIVE'
    AND m.mentor.deleted = false
    AND (
        :studentEmail IS NULL
        OR NOT EXISTS (
            SELECT 1 FROM Enrollment e
            WHERE e.mentorShip.id = m.id
            AND e.student.email = :studentEmail
        )
    )
    ORDER BY m.rating DESC, m.createdAt DESC
""")
    List<MentorshipExploreDto> findTopByMentorEmailOrderByRating(
            @Param("mentorEmail") String mentorEmail,
            @Param("studentEmail") String studentEmail,
            Pageable pageable
    );

    @Query("""
    SELECT 
        m.publicId as id,
        m.publicId as publicId,
        m.title as title,
        m.subtitle as subtitle,
        m.description as description,
        m.category as category,
        m.difficultyLevel as difficultyLevel,
        m.duration as duration,
        m.price as price,
        m.discountPercentage as discountPercentage,
        m.coverImageUrl as coverImageUrl,
        m.status as status,
        m.rating as rating,
        m.mentor.publicId as mentorId,
        CONCAT(m.mentor.firstName, ' ', m.mentor.lastName) as mentorName,
        m.mentor.email as mentorEmail,
        m.mentor.profileImageUrl as mentorProfileImageUrl,
        m.mentor.jobTitle as mentorJobTitle,
        m.mentor.yearsOfExperience as mentorYearsOfExperience
    FROM MentorShip m
    WHERE m.id = :mentorshipId
    """)
    MentorshipDetailsProjection findMentorshipDetailsById(@Param("mentorshipId") Long mentorshipId);

    @Query("""
    SELECT new com.example.gradproj.EduNest.dto.profile.response.MentorProfileForStudent.MentorProfileMentorshipsDto(
        m.publicId,
        m.title,
        m.subtitle,
        m.category,
        m.difficultyLevel,
        m.price,
        m.discountPercentage,
        m.duration,
        m.coverImageUrl
    )
    FROM MentorShip m
    LEFT JOIN m.enrollments e
    WHERE m.mentor.email = :email
    AND m.status = 'ACTIVE'
    GROUP BY m.id, m.title, m.subtitle, m.category, m.difficultyLevel, m.price, m.discountPercentage, m.duration, m.coverImageUrl, m.rating
    ORDER BY m.rating DESC, COUNT(e.id) DESC
    """)
    Page<MentorProfileMentorshipsDto> findMentorshipsByMentorEmail(
            @Param("email") String email,
            Pageable pageable
    );

    @Query("""
    SELECT new com.example.gradproj.EduNest.dto.profile.response.MentorProfileForStudent.MentorProfileMentorshipsDto(
        m.publicId,
        m.title,
        m.subtitle,
        m.category,
        m.difficultyLevel,
        m.price,
        m.discountPercentage,
        m.duration,
        m.coverImageUrl
    )
    FROM MentorShip m
    LEFT JOIN m.enrollments e
    WHERE m.mentor.id = :mentorId
    AND m.status = 'ACTIVE'
    GROUP BY m.id, m.title, m.subtitle, m.category, m.difficultyLevel, m.price, m.discountPercentage, m.duration, m.coverImageUrl, m.rating
    ORDER BY m.rating DESC, COUNT(e.id) DESC
    """)
    Page<MentorProfileMentorshipsDto> findMentorshipsByMentorId(
            @Param("mentorId") Long mentorId,
            Pageable pageable
    );

    @Query("""
    SELECT 
        m.publicId as id,
        m.publicId as publicId,
        m.title as title,
        m.subtitle as subtitle,
        m.description as description,
        m.category as category,
        m.difficultyLevel as difficultyLevel,
        m.duration as duration,
        m.price as price,
        m.discountPercentage as discountPercentage,
        m.coverImageUrl as coverImageUrl,
        m.status as status,
        m.rating as rating,
        m.mentor.publicId as mentorId,
        CONCAT(m.mentor.firstName, ' ', m.mentor.lastName) as mentorName,
        m.mentor.email as mentorEmail,
        m.mentor.profileImageUrl as mentorProfileImageUrl,
        m.mentor.jobTitle as mentorJobTitle,
        m.mentor.yearsOfExperience as mentorYearsOfExperience
    FROM MentorShip m
    WHERE m.publicId = :publicId
    """)
    MentorshipDetailsProjection findMentorshipDetailsByPublicId(@Param("publicId") UUID publicId);

    @Query("""
    SELECT new com.example.gradproj.EduNest.dto.profile.response.MentorProfileForStudent.MentorProfileMentorshipsDto(
        m.publicId,
        m.title,
        m.subtitle,
        m.category,
        m.difficultyLevel,
        m.price,
        m.discountPercentage,
        m.duration,
        m.coverImageUrl
    )
    FROM MentorShip m
    LEFT JOIN m.enrollments e
    WHERE m.mentor.publicId = :publicId
    AND m.status = 'ACTIVE'
    GROUP BY m.id, m.title, m.subtitle, m.category, m.difficultyLevel, m.price, m.discountPercentage, m.duration, m.coverImageUrl, m.rating
    ORDER BY m.rating DESC, COUNT(e.id) DESC
    """)
    Page<MentorProfileMentorshipsDto> findMentorshipsByMentorPublicId(
            @Param("publicId") UUID publicId,
            Pageable pageable
    );
}
