#pragma once

#include <vector>

#include "geometry/geom_types.h"

namespace acopio::geom {

struct TinSolveOptions {
    bool last_perimeter_point_is_closing_shot{false};
    double metric_scale_factor{1.0};          // From ArUco A4 / tape / device calibration
    double material_repose_angle_deg{36.0};   // Natural angle of repose for slope-capped uncertainty
    double manual_peak_height_m{0.0};         // Optional inclinometer peak height (>0 injects crest cap)
    double max_valid_cell_m{0.25};            // Adaptive voxel-median cell size upper bound
};

/**
 * Topographic Constrained Delaunay TIN & Exact Truncated Triangular Prism Volume Solver.
 * - Bowditch loop closure on perimeter walk
 * - RANSAC inclined ground plane fitting
 * - Weighted multi-view 2.5D voxel-median deduplication & Statistical Outlier Removal (SOR)
 * - Bowyer-Watson Delaunay triangulation + constraint edge enforcement + concave polygon clipping
 * - Exact volume integration V = sum(Area_2D * (h1 + h2 + h3) / 3)
 * - Honest uncertainty bounds [V_min, V_max] & coverage % from angle-of-repose occlusion model
 */
class TinDelaunaySolver {
public:
    static VolumeSolveResult SolveFreeStockpile(
        const std::vector<Vec3>& raw_perimeter,
        const std::vector<WeightedPoint3D>& surface_points,
        const TinSolveOptions& options = TinSolveOptions{});

    /**
     * Core TIN triangulation & exact truncated-prism integration on an already-closed
     * CCW 2D polygon and pre-cleaned interior height vertices `(x, y, height_above_base)`.
     * Shared by both Free Stockpile and Bunker Cell solvers!
     */
    static VolumeSolveResult SolveTriangulatedSurface(
        const std::vector<Vec2>& closed_ccw_polygon,
        const std::vector<Vec3>& boundary_xy_height,
        const std::vector<Vec3>& interior_xy_height,
        const BasePlane& base_plane,
        double closure_drift_m,
        double perimeter_m,
        double repose_angle_deg);
};

}  // namespace acopio::geom
