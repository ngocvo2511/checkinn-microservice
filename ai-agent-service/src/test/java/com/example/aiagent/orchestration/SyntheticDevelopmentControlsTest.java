package com.example.aiagent.orchestration;
import com.example.aiagent.nlu.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
class SyntheticDevelopmentControlsTest {
    @Test void asksOnlyForMissingSlotsWhenDestinationIsMissing() {
        var clock = new MutableClock();
        var criteria = SearchCriteriaState.empty().update(patch("{\"checkIn\":\"2026-12-04\",\"checkOut\":\"2026-12-06\"}", SearchCriteriaState.Origin.USER_PROVIDED), clock);
        var answer = new GroundingGate().clarification(criteria);
        assertThat(answer.message()).contains("ở đâu", "người lớn", "trẻ em", "phòng").doesNotContain("ngày");
        assertThat(new GroundingGate().clarification(criteria.update(patch("{\"rooms\":1,\"adults\":2,\"children\":0}", SearchCriteriaState.Origin.USER_CONFIRMED), clock)).message()).doesNotContain("người lớn");
    }
    @Test void invalidCodeExplainsRejectionWithoutAdmittingOtherCriteria() {
        var p = new VietnameseParser().extract("Tìm mã tiện nghi pool-code, loại hình HOTEL.", new MutableClock());
        assertThat(p.clarification()).contains("không hợp lệ"); assertThat(p.fields()).isEmpty();
        var good = new VietnameseParser().extract("Tìm khách sạn ở Huế.",new MutableClock()); assertThat(good.clarification()).isNull();
    }
    @Test void priceClarificationRetainsExplicitUnitAndRangeRequirements() {
        var p = new VietnameseParser().extract("Tìm Hà Nội giá từ 700000 đến 300000/phòng/đêm.",new MutableClock());
        assertThat(p.clarification()).contains("VND", "Giá tối thiểu", "giá tối đa"); assertThat(p.fields()).isEmpty();
    }
    @Test void monetaryQueryEquivalenceIsRestrictedAndExact() throws Exception {
        assertThat(FullSyntheticE2ETest.queryEqual(JSON.readTree("{\"maxPrice\":\"2000000\"}"), JSON.readTree("{\"maxPrice\":\"2E+6\"}"))).isTrue();
        assertThat(FullSyntheticE2ETest.queryEqual(JSON.readTree("{\"maxPrice\":\"9007199254740993\"}"), JSON.readTree("{\"maxPrice\":\"9007199254740992\"}"))).isFalse();
        assertThat(FullSyntheticE2ETest.queryEqual(JSON.readTree("{\"rooms\":\"1\"}"), JSON.readTree("{\"rooms\":\"1.0\"}"))).isFalse();
    }
}
