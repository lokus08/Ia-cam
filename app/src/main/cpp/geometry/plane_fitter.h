#pragma once

#include <vector>

#include "geometry/geom_types.h"

namespace acopio::geom {

/**
 * Robust Plane & Metric-Scale Estimators:
 * 1. RANSAC + Ordinary Least-Squares inclined ground plane fitting z = a*x + b*y + c
 *    (eliminates 10-25% volume errors caused by sloped yards/quarries).
 * 2. RANSAC metric alignment of monocular Depth-Anything-V2-Small relative inverse depth
 *    against ARCore sparse 3D points (turns Galaxy A31 keyframes into metric 3D clouds!).
 */
class PlaneFitter {
public:
    static BasePlane FitInclinedBasePlane(const std::vector<Vec3>& ground_points);

    /**
     * Robustly aligns monocular relative inverse depth values `rel_depth[i]`
     * to ARCore metric depths `metric_depth_m[i]` via model:
     *   inv_metric_z = scale_a * rel_depth + shift_b   (i.e. Z_m = 1 / (a * d_rel + b))
     */
    static DepthScaleFit AlignMonocularDepthRansac(
        const std::vector<double>& rel_depth,
        const std::vector<double>& metric_depth_m,
        double inlier_threshold_m = 0.22);
};

}  // namespace acopio::geom
