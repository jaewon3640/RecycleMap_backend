package com.example.RecycleProject.experiment.discrepancy;

import com.example.RecycleProject.discrepancy.internal.judgement.ErrorRate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 라벨이 붙은 합성 계근 (계약 §7-1). 같은 seed 면 항상 같은 데이터다.
 * 정상: 배출자마다 평균 오차 -1 ~ +1%, 표준편차 1 ~ 3% 인 정규분포. 이상치: 3% 확률로 |오차| 5 ~ 30% (부호는 반반).
 * 편향: 정한 건부터 신고량을 bias 만큼 낮게 적는다 (-8% 면 오차율로는 약 +8.7%).
 */
final class SyntheticWeighings {

    static final double OUTLIER_RATE = 0.03;
    static final double BIAS = -0.08;

    enum Label { NORMAL, OUTLIER, BIASED }

    record Point(BigDecimal declaredKg, BigDecimal netKg, Label label, double injected) {

        BigDecimal errorRate() {
            return ErrorRate.of(declaredKg, netKg);
        }
    }

    private SyntheticWeighings() {
    }

    /** 배출자 한 곳의 계근 count 건. biasFrom 번째(0부터)부터 편향, 편향이 없으면 count 를 준다. */
    static List<Point> generator(Random random, int count, int biasFrom, double bias, double outlierRate) {
        double mean = -0.01 + 0.02 * random.nextDouble();
        double sd = 0.01 + 0.02 * random.nextDouble();
        List<Point> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double net = 500 + 4500 * random.nextDouble();
            boolean outlier = random.nextDouble() < outlierRate;
            double e = outlier ? (random.nextBoolean() ? 1 : -1) * (0.05 + 0.25 * random.nextDouble()) : mean + sd * random.nextGaussian();
            boolean biased = i >= biasFrom;
            double declared = net / (1 + e) * (biased ? 1 + bias : 1);
            points.add(new Point(kg(declared), kg(net), outlier ? Label.OUTLIER : biased ? Label.BIASED : Label.NORMAL, outlier ? Math.abs(e) : 0));
        }
        return points;
    }

    private static BigDecimal kg(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP);
    }
}
