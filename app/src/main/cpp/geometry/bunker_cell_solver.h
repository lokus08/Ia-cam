#pragma once

#include <vector>

#include "geometry/geom_types.h"

namespace acopio::geom {

struct BunkerDefinition {
    int wall_count{3};        // 1 = back wall only, 2 = L-corner (back + left), 3 = U-bunker (back + left + right)
    double width_m{5.0};      // X axis [0 = left .. width_m = right]
    double depth_m{6.0};      // Y axis [0 = back wall .. depth_m = front opening]
    double wall_height_m{2.5};
    double repose_angle_deg{36.0};
};

struct BunkerRapidProfile {
    // Quick 20-second measurements in a saved Box/Cell:
    double back_left_h_m{1.8};
    double back_center_h_m{2.1};
    double back_right_h_m{1.8};
    double mid_left_h_m{1.1};
    double mid_center_h_m{1.4};
    double mid_right_h_m{1.1};
    // Distance from back wall to the front toe of the aggregate slope (left, center, right)
    double toe_from_back_left_m{4.5};
    double toe_from_back_center_m{5.2};
    double toe_from_back_right_m{4.5};
};

/**
 * Exact Bunker / Cell / Warehouse Stockpile Solver (1, 2, or 3 Retaining Walls).
 * Supports BOTH:
 * 1. Dense 3D ARCore / DepthV2 surface point clouds transformed into the Box's local frame
 *    (clipped cleanly against walls and integrated via Constrained Delaunay TIN).
 * 2. Rapid 20-second field profile measurement (heights along walls + front slope toe)
 *    for instant daily stock control in aggregate yards.
 */
class BunkerCellSolver {
public:
    static VolumeSolveResult SolveFromRapidProfile(
        const BunkerDefinition& def,
        const BunkerRapidProfile& profile);

    /**
     * Solves exact bunker volume from 3D points expressed in the bunker's local coordinate frame:
     *   x in [0, width_m], y in [0 = back wall, depth_m = front opening], z = height above floor.
     */
    static VolumeSolveResult SolveFromLocalPointCloud(
        const BunkerDefinition& def,
        const std::vector<WeightedPoint3D>& local_points);
};

}  // namespace acopio::geom
