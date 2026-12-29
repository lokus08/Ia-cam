#pragma once

#include <array>
#include <cmath>
#include <cstdint>
#include <vector>

namespace acopio::geom {

struct Vec2 {
    double x{0.0};
    double y{0.0};
};

struct Vec3 {
    double x{0.0};  // Horizontal East / Right (meters)
    double y{0.0};  // Horizontal North / Forward (meters)
    double z{0.0};  // Vertical Up / Elevation (meters)
};

struct WeightedPoint3D {
    double x{0.0};
    double y{0.0};
    double z{0.0};
    float weight{1.0f};  // confidence / max(0.25, distance^2)
};

/**
 * Inclined ground plane: z_base(x, y) = a*x + b*y + c
 */
struct BasePlane {
    double a{0.0};
    double b{0.0};
    double c{0.0};
    double slope_deg{0.0};
    double rms_residual_m{0.0};

    [[nodiscard]] double ZAt(double x, double y) const noexcept {
        return a * x + b * y + c;
    }
};

struct DepthScaleFit {
    bool valid{false};
    double scale_a{1.0};   // metric_inv_depth = scale_a * rel_depth + shift_b  (or direct)
    double shift_b{0.0};
    int inlier_count{0};
    double rmse_m{0.0};
};

struct TriIndex {
    int i0{0};
    int i1{0};
    int i2{0};
};

struct VolumeSolveResult {
    static constexpr int kHeatmapDim = 64;
    static constexpr int kProfileSamples = 64;

    bool valid{false};
    double volume_m3{0.0};
    double volume_min_m3{0.0};
    double volume_max_m3{0.0};
    double uncertainty_pct{0.0};
    double base_area_m2{0.0};
    double perimeter_m{0.0};
    double max_height_m{0.0};
    double mean_height_m{0.0};
    double coverage_pct{0.0};
    double closure_drift_m{0.0};
    double base_slope_deg{0.0};
    int triangle_count{0};
    int filtered_point_count{0};

    BasePlane base_plane{};
    // Normalized elevation heatmap (meters above inclined base, -1.0f outside polygon)
    std::array<float, kHeatmapDim * kHeatmapDim> heatmap_height_m{};
    // Central elevation cross-section profile (meters)
    std::array<float, kProfileSamples> cross_section_m{};
    // Bounding box of polygon in local XY meters for plotting
    double min_x{0.0};
    double max_x{0.0};
    double min_y{0.0};
    double max_y{0.0};

    // Triangulated 3D surface vertices (x, y, height_above_base) & triangle indices for 3D viewer
    std::vector<Vec3> mesh_vertices;
    std::vector<TriIndex> mesh_triangles;
    std::vector<Vec2> closed_perimeter_xy;
};

enum class StockpileType : int32_t {
    kFreeCone = 0,
    kFreeRidge = 1,
    kFreeIrregular = 2,
    kBunker1Wall = 3,
    kBunker2Wall = 4,
    kBunker3Wall = 5,
    kLargeStockpile = 6
};

enum class RecommendedTool : int32_t {
    kSmartTin3D = 0,          // Full perimeter + multi-view TIN Delaunay (best for free piles)
    kBunkerCellScan = 1,      // 1-3 walls cell scanner (fast front/wall alignment)
    kLargePileHybrid = 2,     // Perimeter + optical inclinometer peak + slope-capped TIN
    kGeometricQuick = 3       // Analytical / No-AR fallback
};

struct SceneClassifierInput {
    // ADE20K semantic segmentation fractions (0.0 .. 1.0)
    float wall_left_ratio{0.0f};
    float wall_center_ratio{0.0f};
    float wall_right_ratio{0.0f};
    float ceiling_ratio{0.0f};
    float sky_ratio{0.0f};
    float ground_pile_ratio{0.0f};

    // ARCore 3D geometry cues from 3-second pre-scan
    int ar_vertical_planes{0};
    bool ar_orthogonal_walls{false};
    bool ar_tracking_stable{true};
    float estimated_width_m{0.0f};
    float estimated_length_m{0.0f};
    float estimated_height_m{0.0f};
    float mean_distance_m{2.5f};
    float concavity_ratio{0.0f};       // 0 = convex, >0.15 = loader bite / irregular
    int multi_crest_count{1};
};

struct SceneClassificationResult {
    StockpileType stockpile_type{StockpileType::kFreeIrregular};
    RecommendedTool recommended_tool{RecommendedTool::kSmartTin3D};
    int detected_walls{0};
    float confidence{0.5f};
    bool is_indoor_shed{false};
};

}  // namespace acopio::geom
