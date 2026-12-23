package io.luna.game.model.mob.bot.schedule;

import com.google.gson.annotations.SerializedName;
import io.luna.util.GsonUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.ToDoubleFunction;
import java.util.random.RandomGenerator;

/**
 * Tunable settings for the ordinary bot population lifecycle.
 *
 * @author lare96
 */
record BotLifecycleSettings(
        boolean enabled,
        @SerializedName("reference_hours") double referenceHours,
        List<Milestone> progression,
        @SerializedName("total_level") List<Point> totalLevel,
        @SerializedName("personality_minimum") double personalityMinimum,
        @SerializedName("personality_maximum") double personalityMaximum,
        @SerializedName("positive_protection") double positiveProtection,
        @SerializedName("negative_maximum") double negativeMaximum,
        @SerializedName("stagnation_maximum") double stagnationMaximum,
        @SerializedName("combined_minimum") double combinedMinimum,
        @SerializedName("combined_maximum") double combinedMaximum,
        @SerializedName("memory_lookback_hours") long memoryLookbackHours,
        @SerializedName("minimum_evidence_hours") long minimumEvidenceHours,
        @SerializedName("minimum_negative_outcomes") int minimumNegativeOutcomes,
        Population dormancy,
        Population retirement,
        List<Break> breaks,
        @SerializedName("duration_adjustment") double durationAdjustment,
        @SerializedName("retirement_minimum_days") int retirementMinimumDays,
        @SerializedName("retirement_review_days") int retirementReviewDays,
        @SerializedName("retirement_maximum_chance_days") int retirementMaximumChanceDays,
        @SerializedName("retirement_initial_return_chance") double retirementInitialReturnChance,
        @SerializedName("retirement_maximum_return_chance") double retirementMaximumReturnChance,
        @SerializedName("reserve_online_share") double reserveOnlineShare,
        @SerializedName("reserve_shortage_minutes") int reserveShortageMinutes,
        @SerializedName("reserve_completed_share") double reserveCompletedShare) {

    static BotLifecycleSettings read(Path path) throws IOException {
        if (!Files.exists(path)) {
            return null;
        }
        BotLifecycleSettings settings = GsonUtils.readAsType(path, BotLifecycleSettings.class);
        if (settings == null) {
            throw new IOException("Missing bot lifecycle configuration.");
        }
        settings.validate();
        return settings;
    }

    private void validate() {
        require(Double.isFinite(referenceHours) && referenceHours > 0.0, "reference_hours");
        validateCurve(progression, Milestone::hours, Milestone::dormancy, true);
        validateCurve(progression, Milestone::hours, Milestone::retirement, true);
        require(progression.getFirst().hours() == 0.0, "first progression milestone");
        for (int i = 1; i < progression.size(); i++) {
            Milestone last = progression.get(i - 1);
            Milestone next = progression.get(i);
            require(next.dormancy() <= last.dormancy() && next.retirement() <= last.retirement(),
                    "progression chances");
        }
        validateCurve(totalLevel, Point::at, Point::multiplier, false);
        requireRange(personalityMinimum, 0.0, 1.0, "personality_minimum");
        requireRange(personalityMaximum, 1.0, 10.0, "personality_maximum");
        requireRange(positiveProtection, 0.0, 1.0, "positive_protection");
        requireRange(negativeMaximum, 1.0, 10.0, "negative_maximum");
        requireRange(stagnationMaximum, 1.0, 10.0, "stagnation_maximum");
        requireRange(combinedMinimum, 0.0, 1.0, "combined_minimum");
        requireRange(combinedMaximum, 1.0, 10.0, "combined_maximum");
        require(memoryLookbackHours > 0 && memoryLookbackHours <= 8760 && minimumEvidenceHours > 0 &&
                minimumEvidenceHours <= memoryLookbackHours && minimumNegativeOutcomes > 0, "memory evidence");
        require(dormancy != null && retirement != null, "population targets");
        dormancy.validate();
        retirement.validate();
        require(dormancy.cap() + retirement.cap() < 1.0, "population caps");
        require(breaks != null && !breaks.isEmpty(), "breaks");
        int previousEnd = 0;
        double totalWeight = 0.0;
        for (Break range : breaks) {
            require(range.minimumDays() > previousEnd && range.maximumDays() >= range.minimumDays() &&
                    range.maximumDays() <= 3650 && Double.isFinite(range.weight()) && range.weight() > 0.0, "break range");
            previousEnd = range.maximumDays();
            totalWeight += range.weight();
        }
        require(Double.isFinite(totalWeight) && totalWeight > 0.0, "break weights");
        requireRange(durationAdjustment, 0.0, 1.0, "duration_adjustment");
        require(retirementMinimumDays > 0 && retirementReviewDays > 0 &&
                retirementMaximumChanceDays > retirementMinimumDays, "retirement review days");
        requireRange(retirementInitialReturnChance, 0.0, 1.0, "retirement_initial_return_chance");
        requireRange(retirementMaximumReturnChance, retirementInitialReturnChance, 1.0,
                "retirement_maximum_return_chance");
        requireRange(reserveOnlineShare, 0.0, 1.0, "reserve_online_share");
        require(reserveShortageMinutes > 0, "reserve_shortage_minutes");
        requireRange(reserveCompletedShare, 0.0, 1.0, "reserve_completed_share");
    }

    private static <T> void validateCurve(List<T> points, ToDoubleFunction<T> at,
                                          ToDoubleFunction<T> value, boolean probability) {
        require(points != null && !points.isEmpty(), "curve");
        double previous = -1;
        for (T point : points) {
            double coordinate = at.applyAsDouble(point);
            require(Double.isFinite(coordinate) && coordinate >= 0 && coordinate > previous, "curve coordinates");
            requireRange(value.applyAsDouble(point), 0.0, probability ? 1.0 : 10.0, "curve value");
            previous = coordinate;
        }
    }

    private static void requireRange(double value, double minimum, double maximum, String name) {
        require(Double.isFinite(value) && value >= minimum && value <= maximum, name);
    }

    private static void require(boolean condition, String name) {
        if (!condition) throw new IllegalArgumentException("Invalid bot lifecycle setting: " + name);
    }

    static <T> double interpolate(List<T> points, double at, ToDoubleFunction<T> x, ToDoubleFunction<T> y) {
        T previous = points.getFirst();
        if (at <= x.applyAsDouble(previous)) return y.applyAsDouble(previous);
        for (int i = 1; i < points.size(); i++) {
            T next = points.get(i);
            if (at <= x.applyAsDouble(next)) {
                double fraction = (at - x.applyAsDouble(previous)) /
                        (x.applyAsDouble(next) - x.applyAsDouble(previous));
                return y.applyAsDouble(previous) + fraction * (y.applyAsDouble(next) - y.applyAsDouble(previous));
            }
            previous = next;
        }
        return y.applyAsDouble(previous);
    }

    double base(double hours, boolean retire) {
        return interpolate(progression, hours, Milestone::hours, retire ? Milestone::retirement : Milestone::dormancy);
    }

    int band(double hours) {
        int band = 0;
        while (band + 1 < progression.size() && hours >= progression.get(band + 1).hours()) band++;
        return band;
    }

    double levelModifier(int level) {
        return interpolate(totalLevel, level, Point::at, Point::multiplier);
    }

    long drawBreakMinutes(RandomGenerator random, double inclination) {
        double weight = breaks.stream().mapToDouble(Break::weight).sum();
        double roll = random.nextDouble(weight);
        Break range = breaks.getLast();
        for (Break candidate : breaks) {
            roll -= candidate.weight();
            if (roll < 0.0) {
                range = candidate;
                break;
            }
        }
        double days = random.nextDouble(range.minimumDays(), range.maximumDays() + 1.0);
        double adjusted = days * (1.0 + durationAdjustment * Math.clamp(inclination, -1.0, 1.0));
        return Math.round(1440.0 * Math.clamp(adjusted, breaks.getFirst().minimumDays(), breaks.getLast().maximumDays()));
    }

    double returnChance(double retiredDays) {
        double fraction = Math.clamp((retiredDays - retirementMinimumDays) /
                (retirementMaximumChanceDays - (double) retirementMinimumDays), 0.0, 1.0);
        return retirementInitialReturnChance + fraction * (retirementMaximumReturnChance - retirementInitialReturnChance);
    }

    /**
     * An account progression milestone.
     *
     * @author lare96
     */
    record Milestone(double hours, double dormancy, double retirement) {}

    /**
     * A control point of a linearly interpolated multiplier.
     *
     * @author lare96
     */
    record Point(double at, double multiplier) {}

    /**
     * Saved population targets, admission caps and pressure curve.
     *
     * @author lare96
     */
    record Population(double target, double cap, List<Point> pressure) {

        void validate() {
            requireRange(target, 0.0, 1.0, "target");
            requireRange(cap, target, 1.0, "cap");
            validateCurve(pressure, Point::at, Point::multiplier, false);
            require(target > 0.0 || cap == 0.0, "population target");
            require(pressure.getLast().at() <= 2.0, "population pressure");
            for (int i = 1; i < pressure.size(); i++) {
                require(pressure.get(i).multiplier() <= pressure.get(i - 1).multiplier(), "population pressure");
            }
        }

        double multiplier(int count, int total) {
            if (total <= 0 || count >= Math.floor(cap * total)) return 0.0;
            double share = (double) count / total;
            double position = share <= target ? share / target :
                    1.0 + (share - target) / (cap - target);
            return interpolate(pressure, position, Point::at, Point::multiplier);
        }
    }

    /**
     * One weighted range of real-world dormancy durations.
     *
     * @author lare96
     */
    record Break(@SerializedName("minimum_days") int minimumDays,
                 @SerializedName("maximum_days") int maximumDays, double weight) {}
}
