package likelion.festivalscope.analysis.service;

import jakarta.persistence.EntityManager;
import likelion.festivalscope.analysis.entity.AnalysisItemType;
import likelion.festivalscope.analysis.entity.AnalysisStatus;
import likelion.festivalscope.analysis.entity.FestivalAnalysis;
import likelion.festivalscope.analysis.entity.FestivalAnalysisItem;
import likelion.festivalscope.analysis.entity.FestivalAnalysisTrendKeyword;
import likelion.festivalscope.analysis.entity.PeriodType;
import likelion.festivalscope.global.exception.BusinessException;
import likelion.festivalscope.global.exception.ErrorCode;
import likelion.festivalscope.plan.entity.FestivalPlan;
import likelion.festivalscope.plan.entity.FestivalPlanTheme;
import likelion.festivalscope.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class FestivalAnalysisDeletionServiceTest {
    @Autowired FestivalAnalysisDeletionService deletionService;
    @Autowired EntityManager em;

    @Test
    void deletesAnalysisChildrenAndUnusedPlan() {
        FestivalPlan plan = plan();
        FestivalAnalysis analysis = analysis(plan, AnalysisStatus.COMPLETED, LocalDateTime.now());
        em.flush();
        em.clear();

        deletionService.delete(analysis.getFestivalAnalysisId());

        Long analysisId = analysis.getFestivalAnalysisId();
        assertThat(em.find(FestivalAnalysis.class, analysisId)).isNull();
        assertThat(itemCount(analysisId)).isZero();
        assertThat(count("select count(k) from FestivalAnalysisTrendKeyword k"
                + " where k.festivalAnalysisItem.festivalAnalysis.festivalAnalysisId = :id", analysisId)).isZero();
        assertThat(em.find(FestivalPlan.class, plan.getFestivalPlanId())).isNull();
        assertThat(count("select count(t) from FestivalPlanTheme t where t.festivalPlan.festivalPlanId = :id",
                plan.getFestivalPlanId())).isZero();
    }

    @Test
    void keepsPlanWhenAnotherAnalysisRemains() {
        FestivalPlan plan = plan();
        FestivalAnalysis deleted = analysis(plan, AnalysisStatus.FAILED, LocalDateTime.now());
        FestivalAnalysis kept = analysis(plan, AnalysisStatus.COMPLETED, LocalDateTime.now());
        em.flush();
        em.clear();

        deletionService.delete(deleted.getFestivalAnalysisId());

        assertThat(em.find(FestivalAnalysis.class, kept.getFestivalAnalysisId())).isNotNull();
        assertThat(em.find(FestivalPlan.class, plan.getFestivalPlanId())).isNotNull();
        assertThat(itemCount(deleted.getFestivalAnalysisId())).isZero();
        assertThat(itemCount(kept.getFestivalAnalysisId())).isEqualTo(AnalysisItemType.values().length);
    }

    @Test
    void rejectsRecentlyStartedProcessingAnalysis() {
        FestivalAnalysis analysis = analysis(plan(), AnalysisStatus.PROCESSING, LocalDateTime.now());
        em.flush();

        assertThatThrownBy(() -> deletionService.delete(analysis.getFestivalAnalysisId()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ANALYSIS_IN_PROGRESS);
    }

    @Test
    void allowsStaleProcessingAnalysis() {
        FestivalAnalysis analysis = analysis(plan(), AnalysisStatus.PROCESSING, LocalDateTime.now().minusHours(2));
        em.flush();
        em.clear();

        deletionService.delete(analysis.getFestivalAnalysisId());

        assertThat(em.find(FestivalAnalysis.class, analysis.getFestivalAnalysisId())).isNull();
    }

    private FestivalPlan plan() {
        User user = User.builder().email(UUID.randomUUID() + "@test.local").password("x").build();
        em.persist(user);
        FestivalPlan plan = FestivalPlan.builder().user(user).festivalName("삭제 테스트 축제").sido("경기").sigungu("수원시").build();
        em.persist(plan);
        em.persist(FestivalPlanTheme.builder().festivalPlan(plan).themeCode("HT01").themeTag("역사인물·사건").build());
        return plan;
    }

    private FestivalAnalysis analysis(FestivalPlan plan, AnalysisStatus status, LocalDateTime startedAt) {
        FestivalAnalysis analysis = FestivalAnalysis.builder().festivalPlan(plan).analysisVersion("v1.0")
                .analysisStatus(status).startedAt(startedAt).build();
        em.persist(analysis);
        for (AnalysisItemType type : AnalysisItemType.values()) {
            FestivalAnalysisItem item = FestivalAnalysisItem.builder().festivalAnalysis(analysis).itemType(type).build();
            em.persist(item);
            if (type == AnalysisItemType.TREND_FIT) {
                em.persist(FestivalAnalysisTrendKeyword.builder().festivalAnalysisItem(item).keyword("능행차")
                        .periodType(PeriodType.YEARLY).periodYear(2026).interestValue(BigDecimal.TEN).build());
            }
        }
        return analysis;
    }

    private long itemCount(Long analysisId) {
        return count("select count(i) from FestivalAnalysisItem i where i.festivalAnalysis.festivalAnalysisId = :id", analysisId);
    }

    private long count(String jpql, Long id) {
        return em.createQuery(jpql, Long.class).setParameter("id", id).getSingleResult();
    }
}
