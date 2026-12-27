package likelion.festivalscope.analysis.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import likelion.festivalscope.analysis.dto.response.FestivalAnalysisResponse;
import likelion.festivalscope.analysis.dto.response.FinalReportResponse;
import likelion.festivalscope.analysis.dto.response.TargetVisitorResponse;
import likelion.festivalscope.analysis.dto.response.TrendFitResponse;
import likelion.festivalscope.analysis.dto.response.DemandFitResponse;
import likelion.festivalscope.analysis.weather.dto.WeatherRiskResponse;
import likelion.festivalscope.analysis.dto.response.ConflictRiskResponse;
import likelion.festivalscope.analysis.dto.response.TourismLinkageResponse;
import likelion.festivalscope.analysis.service.FestivalAnalysisDeletionService;
import likelion.festivalscope.analysis.service.FestivalAnalysisService;
import likelion.festivalscope.analysis.orchestration.FestivalAnalysisOrchestrator;
import likelion.festivalscope.analysis.orchestration.AnalysisProgressService;
import likelion.festivalscope.global.response.ErrorResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import likelion.festivalscope.analysis.dto.response.AnalysisListResponse;

@RestController
@RequiredArgsConstructor
@Tag(name = "Festival Analysis", description = "축제 기획안 분석 실행 및 결과 조회 API")
public class FestivalAnalysisController {
    private final FestivalAnalysisService festivalAnalysisService;
    private final FestivalAnalysisDeletionService festivalAnalysisDeletionService;
    private final FestivalAnalysisOrchestrator festivalAnalysisOrchestrator;
    private final AnalysisProgressService analysisProgressService;

    @Operation(summary = "사용자 분석 목록 조회", description = "로그인한 사용자가 완료한 축제 분석 목록을 최신 기획안 입력일 순으로 조회합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "분석 목록 조회 성공"),
            @ApiResponse(responseCode = "401", description = "인증되지 않은 요청", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses")
    public Page<AnalysisListResponse> getAnalysisList(
            @Parameter(description = "페이지 번호(0부터 시작)", example = "0")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "페이지 크기", example = "10")
            @RequestParam(defaultValue = "10") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("page must be >= 0 and size must be between 1 and 100");
        }
        return festivalAnalysisService.getAnalysisList(PageRequest.of(page, size));
    }

    @Operation(summary = "축제 기획안 분석 실행", description = "저장된 축제 기획안을 기반으로 분석을 실행합니다. 현재 TARGET_VISITOR와 TREND_FIT 분석이 구현되어 있습니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "분석 실행 성공", content = @Content(schema = @Schema(implementation = likelion.festivalscope.global.response.ApiResponse.class))),
            @ApiResponse(responseCode = "404", description = "기획안을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "분석 실행 또는 외부 데이터 연동 실패", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @PostMapping("/api/festival-plans/{planId}/analyses")
    @ResponseStatus(HttpStatus.CREATED)
    public Long execute(@Parameter(description = "분석할 FestivalPlan ID", example = "1") @PathVariable Long planId) {
        Long analysisId = festivalAnalysisService.createAnalysis(planId);
        festivalAnalysisOrchestrator.start(analysisId);
        return analysisId;
    }

    @GetMapping(value = "/api/analyses/{analysisId}/progress", produces = "text/event-stream")
    public SseEmitter progress(@PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return analysisProgressService.subscribe(analysisId);
    }

    @Operation(summary = "축제 분석 결과 요약 조회", description = "분석 결과의 종합 점수, 분석 상태 및 분석 항목 목록을 조회합니다. 각 항목의 상세 데이터는 별도 상세 API에서 조회합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "분석 결과 조회 성공", content = @Content(schema = @Schema(implementation = FestivalAnalysisResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 결과를 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}")
    public FestivalAnalysisResponse getAnalysis(@Parameter(description = "조회할 FestivalAnalysis ID", example = "1") @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getAnalysis(analysisId);
    }

    @Operation(summary = "축제 분석 삭제", description = "분석 결과와 하위 분석 데이터를 삭제합니다. 같은 기획안에 남은 분석이 없으면 업로드한 기획안도 함께 삭제합니다. 진행 중(시작 후 30분 이내)인 분석은 삭제할 수 없습니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "분석 삭제 성공"),
            @ApiResponse(responseCode = "403", description = "본인의 분석이 아님", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 결과를 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "409", description = "분석이 진행 중", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @DeleteMapping("/api/analyses/{analysisId}")
    public void deleteAnalysis(@Parameter(description = "삭제할 FestivalAnalysis ID", example = "1") @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        festivalAnalysisDeletionService.delete(analysisId);
    }

    @Operation(summary = "최종 리포트 조회", description = "요약 화면 데이터와 동일한 festival_analysis_id의 전체 추천 결과를 함께 조회합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "최종 리포트 조회 성공", content = @Content(schema = @Schema(implementation = FinalReportResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 결과를 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}/report")
    public FinalReportResponse getFinalReport(
            @Parameter(description = "조회할 FestivalAnalysis ID", example = "1")
            @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getFinalReport(analysisId);
    }

    @Operation(summary = "목표 방문객 타당성 상세 조회", description = "설정된 목표 방문객 수와 유사 축제의 실제 방문객 규모를 비교한 상세 분석 결과를 조회합니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "TARGET_VISITOR 상세 조회 성공", content = @Content(schema = @Schema(implementation = TargetVisitorResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 또는 분석 항목을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}/items/TARGET_VISITOR")
    public TargetVisitorResponse getTargetVisitor(@Parameter(description = "조회할 FestivalAnalysis ID", example = "1") @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getTargetVisitor(analysisId);
    }

    @Operation(summary = "트렌드 핏 상세 조회", description = "네이버 데이터랩 검색 관심도를 기반으로 축제 콘텐츠 관련 키워드의 최근 관심 흐름을 조회합니다. 현재 TREND_FIT 점수 정책은 미확정이므로 score는 null일 수 있으며 null은 0점이 아닙니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "TREND_FIT 상세 조회 성공", content = @Content(schema = @Schema(implementation = TrendFitResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 또는 분석 항목을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "Naver DataLab 연동 또는 분석 스냅샷 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}/items/TREND_FIT")
    public TrendFitResponse getTrendFit(@Parameter(description = "조회할 FestivalAnalysis ID", example = "1") @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getTrendFit(analysisId);
    }
    @Operation(summary = "지역·시기 관광수요 적합성 상세 조회", description = "동일 광역권 유사 행정지역 대비 관광수요, 최근 3개년 월별 및 개최월 주차별 관광수요, 버스·도시철도 접근성을 조회합니다. score는 정책 미정으로 null일 수 있으며 0점을 의미하지 않습니다. weeklyDemand의 referenceOnly=true는 5주차 실제 일수가 3일 미만이라 추천 주차 선정에서 제외된 참고 데이터입니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "DEMAND_FIT 상세 조회 성공", content = @Content(schema = @Schema(implementation = DemandFitResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 또는 분석 항목을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "관광수요·접근성 외부 API 오류", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}/items/DEMAND_FIT")
    public DemandFitResponse getDemandFit(@Parameter(description = "조회할 FestivalAnalysis ID", example = "1") @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getDemandFit(analysisId);
    }

    @Operation(summary = "WEATHER_RISK 상세 조회")
    @GetMapping("/api/analyses/{analysisId}/items/WEATHER_RISK")
    public WeatherRiskResponse getWeatherRisk(@PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getWeatherRisk(analysisId);
    }

    @Operation(summary = "CONFLICT_RISK 상세 조회")
    @GetMapping("/api/analyses/{analysisId}/items/CONFLICT_RISK")
    public ConflictRiskResponse getConflictRisk(@PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getConflictRisk(analysisId);
    }
    /*

    @Operation(summary = "WEATHER_RISK API 테스트", description = "분석 결과나 snapshot을 저장하지 않고 축제 계획의 좌표와 기간으로 날씨 분석만 실행합니다.")
    */
    @Operation(
            summary = "관광 연계 잠재력 상세 조회",
            description = "분석 당시 저장된 TourAPI 위치기반 관광정보 snapshot을 조회합니다. 외부 API를 다시 호출하지 않으며, 관광·문화 / 음식·쇼핑 / 숙박 후보 POI는 각 그룹별 최대 5개를 거리순으로 반환합니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "TOURISM_LINKAGE 상세 조회 성공", content = @Content(schema = @Schema(implementation = TourismLinkageResponse.class))),
            @ApiResponse(responseCode = "401", description = "인증되지 않은 요청", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "분석 결과에 대한 접근 권한 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "분석 또는 TOURISM_LINKAGE snapshot을 찾을 수 없음", content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    })
    @GetMapping("/api/analyses/{analysisId}/items/TOURISM_LINKAGE")
    public TourismLinkageResponse getTourismLinkage(
            @Parameter(description = "조회할 FestivalAnalysis ID", example = "1")
            @PathVariable Long analysisId) {
        festivalAnalysisService.verifyAnalysisOwner(analysisId);
        return festivalAnalysisService.getTourismLinkage(analysisId);
    }

    @GetMapping("/api/festival-plans/{planId}/weather-risk/test")
    public WeatherRiskResponse testWeatherRisk(@PathVariable Long planId) {
        return festivalAnalysisService.testWeatherRisk(planId);
    }
}
