#pragma once

#include <vector>

#include "geometry/geom_types.h"

namespace acopio::geom {

struct BowditchResult {
    std::vector<Vec3> adjusted_vertices;
    double closure_error_m{0.0};
    double total_perimeter_m{0.0};
};

/**
 * Applies the Topographic Compass Rule (Bowditch adjustment) to an open perimeter walk
 * returning near the starting vertex, proportionally redistributing accumulated ARCore
 * VIO drift across all traversed segments.
 *
 * Also supports exact uniform metric scale calibration (e.g. from an ArUco A4 reference
 * marker or known Box wall width).
 */
class BowditchClosure {
public:
    /**
     * Adjusts `raw_walk` so the closing loop meets P0 seamlessly.
     * If `last_point_is_closing_shot` is true, the last vertex is treated as a re-observation
     * of vertex 0 and removed after redistributing the closure residual (P0 - P_last).
     */
    static BowditchResult AdjustLoop(
        const std::vector<Vec3>& raw_walk,
        bool last_point_is_closing_shot = false);

    /**
     * Applies uniform metric scale factor around the horizontal centroid of `points`.
     * Useful when calibrating ARCore scale against an ArUco reference or tape measurement.
     */
    static void ApplyMetricScale(
        std::vector<Vec3>& points,
        double scale_factor,
        const Vec3& pivot);

    static void ApplyMetricScale(
        std::vector<WeightedPoint3D>& points,
        double scale_factor,
        const Vec3& pivot);

    /** Computes 2D polygon signed area (Shoelace formula; positive if CCW). */
    static double SignedPolygonArea2D(const std::vector<Vec2>& poly) noexcept;

    /** Untangles accidental figure-8 crossed perimeter taps via 2-opt while preserving valid concave polygons. */
    static bool UntangleSelfIntersections2Opt(std::vector<Vec3>& poly);

    /** Ensures counter-clockwise vertex ordering for consistent CDT orientation. */
    static void EnsureCounterClockwise(std::vector<Vec2>& poly);
    static void EnsureCounterClockwise(std::vector<Vec3>& poly);

    /** Exact ray-casting point-in-polygon test supporting arbitrary concave polygons. */
    static bool PointInPolygon2D(const Vec2& p, const std::vector<Vec2>& poly) noexcept;
};

}  // namespace acopio::geom
