package likelion.festivalscope.analysis.service;

import jakarta.persistence.EntityManager;
import likelion.festivalscope.analysis.entity.AnalysisStatus;
import likelion.festivalscope.analysis.entity.FestivalAnalysis;
import likelion.festivalscope.analysis.repository.FestivalAnalysisRepository;
import likelion.festivalscope.global.exception.BusinessException;
import likelion.festivalscope.global.exception.ErrorCode;
import likelion.festivalscope.global.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 분석 1건과 그 하위 스냅샷을 FK 순서대로 삭제한다.
 * 같은 기획안에 남은 분석이 없으면 기획안(테마·프로그램 포함)도 함께 삭제한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FestivalAnalysisDeletionService {
    /** 이 시간보다 오래 PROCESSING 상태인 분석은 서버 재시작 등으로 중단된 것으로 보고 삭제를 허용한다. */
    static final Duration STALE_PROCESSING_THRESHOLD = Duration.ofMinutes(30);

    private static final List<String> ITEM_CHILD_ENTITIES = List.of(
            "FestivalAnalysisRecommendation",
            "FestivalAnalysisAccessibility",
            "FestivalAnalysisConflictEvent",
            "FestivalAnalysisConflict",
            "FestivalAnalysisDemand",
            "FestivalAnalysisInterpretationSnapshot",
            "FestivalAnalysisPoi",
            "FestivalAnalysisSimilar",
            "FestivalAnalysisTargetVisitor",
            "FestivalAnalysisTourismLinkage",
            "FestivalAnalysisTrendKeyword",
            "FestivalAnalysisWeather",
            "FestivalAnalysisWeatherRiskSnapshot");

    private final FestivalAnalysisRepository festivalAnalysisRepository;
    private final EntityManager entityManager;

    @Transactional
    public void delete(Long analysisId) {
        FestivalAnalysis analysis = festivalAnalysisRepository.findById(analysisId)
                .orElseThrow(() -> new ResourceNotFoundException("분석 결과를 찾을 수 없습니다: " + analysisId));
        if (isRunning(analysis, LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.ANALYSIS_IN_PROGRESS);
        }
        Long planId = analysis.getFestivalPlan().getFestivalPlanId();

        List<Long> itemIds = entityManager.createQuery(
                        "select i.festivalAnalysisItemId from FestivalAnalysisItem i"
                                + " where i.festivalAnalysis.festivalAnalysisId = :analysisId", Long.class)
                .setParameter("analysisId", analysisId)
                .getResultList();

        entityManager.createQuery("delete from FestivalAnalysisRecommendation r"
                        + " where r.festivalAnalysis.festivalAnalysisId = :analysisId")
                .setParameter("analysisId", analysisId)
                .executeUpdate();
        if (!itemIds.isEmpty()) {
            for (String entity : ITEM_CHILD_ENTITIES) {
                entityManager.createQuery("delete from " + entity + " c"
                                + " where c.festivalAnalysisItem.festivalAnalysisItemId in :itemIds")
                        .setParameter("itemIds", itemIds)
                        .executeUpdate();
            }
            entityManager.createQuery("delete from FestivalAnalysisItem i where i.festivalAnalysisItemId in :itemIds")
                    .setParameter("itemIds", itemIds)
                    .executeUpdate();
        }
        entityManager.createQuery("delete from FestivalAnalysis a where a.festivalAnalysisId = :analysisId")
                .setParameter("analysisId", analysisId)
                .executeUpdate();

        boolean planDeleted = deletePlanIfUnused(planId);
        entityManager.clear();
        log.info("Festival analysis deleted: analysisId={}, itemCount={}, planId={}, planDeleted={}",
                analysisId, itemIds.size(), planId, planDeleted);
    }

    static boolean isRunning(FestivalAnalysis analysis, LocalDateTime now) {
        if (analysis.getAnalysisStatus() != AnalysisStatus.PROCESSING) return false;
        LocalDateTime startedAt = analysis.getStartedAt();
        return startedAt != null && startedAt.isAfter(now.minus(STALE_PROCESSING_THRESHOLD));
    }

    private boolean deletePlanIfUnused(Long planId) {
        Long remaining = entityManager.createQuery(
                        "select count(a) from FestivalAnalysis a where a.festivalPlan.festivalPlanId = :planId", Long.class)
                .setParameter("planId", planId)
                .getSingleResult();
        if (remaining > 0) return false;
        for (String entity : List.of("FestivalPlanTheme", "FestivalPlanProgram")) {
            entityManager.createQuery("delete from " + entity + " c where c.festivalPlan.festivalPlanId = :planId")
                    .setParameter("planId", planId)
                    .executeUpdate();
        }
        entityManager.createQuery("delete from FestivalPlan p where p.festivalPlanId = :planId")
                .setParameter("planId", planId)
                .executeUpdate();
        return true;
    }
}
