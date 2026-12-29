#pragma once

#include "geometry/geom_types.h"

namespace acopio::geom {

enum class GeometricShape : int32_t {
    kCone = 0,
    kConeFrustum = 1,
    kPyramidFrustum = 2,
    kTrapezoidalRidge = 3,
    kPrismoidalSections = 4
};

struct GeometricCalcOutput {
    double volume_m3{0.0};
    double base_area_m2{0.0};
    double slope_angle_deg{0.0};
};

/**
 * Exact Analytical Volume Formulas (for rapid field checks, giant stockpiles > 5 m,
 * or non-ARCore fallback) + Optical Inclinometer Trigonometry + Neuro-Geometric
 * Stockpile Scene Auto-Classifier.
 */
class GeometricAndClassifier {
public:
    static GeometricCalcOutput SolveShape(
        GeometricShape shape,
        double p1,
        double p2,
        double p3,
        double p4,
        double p5) noexcept;

    /**
     * Computes height H (meters) from horizontal distance `d_m` to stockpile toe
     * and camera pitch angles at base (`alpha_base_deg`) and peak (`alpha_peak_deg`):
     *   H = d_m * (tan(alpha_peak) - tan(alpha_base))
     */
    static double ComputeInclinometerHeight(
        double horizontal_dist_m,
        double alpha_base_deg,
        double alpha_peak_deg) noexcept;

    /**
     * Fuses ADE20K semantic segmentation wall/sky/ceiling ratios + ARCore 3D vertical planes
     * + 3D point cloud PCA to identify stockpile type and auto-select the most accurate tool.
     */
    static SceneClassificationResult ClassifyScene(const SceneClassifierInput& input) noexcept;
};

}  // namespace acopio::geom
