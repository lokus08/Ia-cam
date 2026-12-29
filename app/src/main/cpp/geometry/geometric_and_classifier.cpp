#include "geometry/geometric_and_classifier.h"

#include <algorithm>
#include <cmath>

namespace acopio::geom {

namespace {
constexpr double kPi = 3.14159265358979323846;
}  // namespace

GeometricCalcOutput GeometricAndClassifier::SolveShape(
    GeometricShape shape,
    double p1,
    double p2,
    double p3,
    double p4,
    double p5) noexcept {
    GeometricCalcOutput out;
    const double a = std::max(0.0, p1);
    const double b = std::max(0.0, p2);
    const double c = std::max(0.0, p3);
    const double d = std::max(0.0, p4);
    const double e = std::max(0.0, p5);

    switch (shape) {
        case GeometricShape::kCone: {
            // p1 = base diameter (m), p2 = height (m)
            const double r = 0.5 * a;
            const double h = b;
            out.base_area_m2 = kPi * r * r;
            out.volume_m3 = (out.base_area_m2 * h) / 3.0;
            out.slope_angle_deg = (r > 1e-4) ? (std::atan(h / r) * 180.0 / kPi) : 0.0;
            break;
        }
        case GeometricShape::kConeFrustum: {
            // p1 = base diameter D, p2 = top diameter d_top, p3 = height H
            const double r1 = 0.5 * a;
            const double r2 = 0.5 * std::min(b, a);
            const double h = c;
            out.base_area_m2 = kPi * r1 * r1;
            out.volume_m3 = (kPi * h / 3.0) * (r1 * r1 + r1 * r2 + r2 * r2);
            const double run = std::max(1e-4, r1 - r2);
            out.slope_angle_deg = std::atan(h / run) * 180.0 / kPi;
            break;
        }
        case GeometricShape::kPyramidFrustum: {
            // p1 = base L, p2 = base W, p3 = top l, p4 = top w, p5 = height H
            const double a1 = a * b;
            const double a2 = std::min(c, a) * std::min(d, b);
            const double h = e;
            out.base_area_m2 = a1;
            out.volume_m3 = (h / 3.0) * (a1 + a2 + std::sqrt(std::max(0.0, a1 * a2)));
            const double run = std::max(1e-4, 0.5 * (b - std::min(d, b)));
            out.slope_angle_deg = std::atan(h / run) * 180.0 / kPi;
            break;
        }
        case GeometricShape::kTrapezoidalRidge: {
            // Windrow / Camellón with sloped ends (exact prismoidal decomposition):
            // p1 = base length L, p2 = base width W, p3 = crest length l_top, p4 = crest width w_top, p5 = height H
            const double L = a;
            const double W = b;
            const double l = std::min(c, L);
            const double w = std::min(d, W);
            const double H = e;
            out.base_area_m2 = L * W;
            // Exact prismoidal formula for truncated rectangular ridge / hip-roof stockpile:
            // V = (H / 6) * [ L*W + l*w + (L + l)*(W + w) ]
            out.volume_m3 = (H / 6.0) * (L * W + l * w + (L + l) * (W + w));
            const double run = std::max(1e-4, 0.5 * (W - w));
            out.slope_angle_deg = std::atan(H / run) * 180.0 / kPi;
            break;
        }
        case GeometricShape::kPrismoidalSections: {
            // Cross-section Prismoidal formula: p1 = length L, p2 = A1, p3 = Am (mid), p4 = A2, p5 = base width
            const double L = a;
            out.volume_m3 = (L / 6.0) * (b + 4.0 * c + d);
            out.base_area_m2 = L * std::max(0.5, e);
            out.slope_angle_deg = 0.0;
            break;
        }
    }
    return out;
}

double GeometricAndClassifier::ComputeInclinometerHeight(
    double horizontal_dist_m,
    double alpha_base_deg,
    double alpha_peak_deg) noexcept {
    if (horizontal_dist_m <= 0.1) {
        return 0.0;
    }
    const double base_rad = std::clamp(alpha_base_deg, -82.0, 82.0) * (kPi / 180.0);
    const double peak_rad = std::clamp(alpha_peak_deg, -82.0, 82.0) * (kPi / 180.0);
    return std::max(0.0, horizontal_dist_m * (std::tan(peak_rad) - std::tan(base_rad)));
}

SceneClassificationResult GeometricAndClassifier::ClassifyScene(
    const SceneClassifierInput& in) noexcept {
    SceneClassificationResult res;
    res.is_indoor_shed = (in.ceiling_ratio >= 0.10f && in.sky_ratio < 0.08f);

    // 1. Fuse ADE20K neural wall detections + ARCore 3D vertical planes to count retaining walls
    int neural_walls = 0;
    if (in.wall_left_ratio >= 0.16f) ++neural_walls;
    if (in.wall_center_ratio >= 0.18f) ++neural_walls;
    if (in.wall_right_ratio >= 0.16f) ++neural_walls;

    const int ar_walls = std::clamp(in.ar_vertical_planes, 0, 3);
    int walls = 0;
    if (ar_walls > 0 && neural_walls > 0) {
        walls = std::clamp(std::max(ar_walls, neural_walls), 1, 3);
    } else if (ar_walls > 0) {
        walls = ar_walls;
    } else if (neural_walls >= 2 || (neural_walls == 1 && (in.wall_center_ratio >= 0.24f || res.is_indoor_shed))) {
        walls = neural_walls;
    }
    res.detected_walls = walls;

    // 2. If ARCore tracking is unavailable/unstable, auto-select Geometric + Inclinometer fallback
    if (!in.ar_tracking_stable) {
        res.stockpile_type = (walls > 0) ? StockpileType::kBunker3Wall : StockpileType::kLargeStockpile;
        res.recommended_tool = RecommendedTool::kGeometricQuick;
        res.confidence = 0.72f;
        return res;
    }

    // 3. Bunker / Cell / Warehouse Stockpiles (1, 2, or 3 retaining walls)
    if (walls >= 1) {
        res.stockpile_type = (walls >= 3)
                                 ? StockpileType::kBunker3Wall
                                 : ((walls == 2) ? StockpileType::kBunker2Wall : StockpileType::kBunker1Wall);
        res.recommended_tool = RecommendedTool::kBunkerCellScan;
        const float agreement = (ar_walls > 0 && neural_walls > 0) ? 0.93f : 0.80f;
        res.confidence = std::clamp(agreement + (in.ar_orthogonal_walls ? 0.04f : 0.0f), 0.65f, 0.98f);
        return res;
    }

    // 4. Giant Outdoor Stockpiles (> 4.5 m tall or > 6.5 m distant) -> Hybrid Perimeter + Inclinometer
    if (in.estimated_height_m >= 4.5f || in.mean_distance_m >= 6.5f) {
        res.stockpile_type = StockpileType::kLargeStockpile;
        res.recommended_tool = RecommendedTool::kLargePileHybrid;
        res.confidence = 0.86f;
        return res;
    }

    // 5. Open-air free stockpiles: distinguish Cone vs Ridge/Camellón vs Irregular (loader bites)
    const float short_side = std::max(0.3f, std::min(in.estimated_width_m, in.estimated_length_m));
    const float long_side = std::max(in.estimated_width_m, in.estimated_length_m);
    const float aspect = long_side / short_side;

    if (in.concavity_ratio >= 0.14f || in.multi_crest_count >= 2) {
        res.stockpile_type = StockpileType::kFreeIrregular;
        res.recommended_tool = RecommendedTool::kSmartTin3D;
        res.confidence = 0.91f;
    } else if (aspect >= 1.55f) {
        res.stockpile_type = StockpileType::kFreeRidge;
        res.recommended_tool = RecommendedTool::kSmartTin3D;
        res.confidence = 0.87f;
    } else {
        res.stockpile_type = StockpileType::kFreeCone;
        res.recommended_tool = RecommendedTool::kSmartTin3D;
        res.confidence = 0.85f;
    }

    return res;
}

}  // namespace acopio::geom
