#include <cmath>
#include <cstdlib>
#include <iostream>
#include <vector>

#include "geometry/bowditch_closure.h"
#include "geometry/bunker_cell_solver.h"
#include "geometry/geometric_and_classifier.h"
#include "geometry/plane_fitter.h"
#include "geometry/tin_delaunay_solver.h"

#define REQUIRE(cond)                                                               \
    do {                                                                            \
        if (!(cond)) {                                                              \
            std::cerr << "[FAIL] " << __FILE__ << ":" << __LINE__ << ": " #cond     \
                      << "\n";                                                      \
            std::exit(1);                                                           \
        }                                                                           \
    } while (false)

namespace {

using namespace acopio::geom;

bool Near(double a, double b, double tol) {
    return std::fabs(a - b) <= tol;
}

void TestBowditchLoopClosure() {
    // 10m x 10m square walk (40 m perimeter) with +0.40 m X drift on return to origin
    std::vector<Vec3> walk{
        {0.0, 0.0, 0.0},
        {10.1, 0.0, 0.0},
        {10.2, 10.0, 0.0},
        {0.3, 10.0, 0.0},
        {0.4, 0.0, 0.0},  // Closing shot re-observing origin
    };
    const auto res = BowditchClosure::AdjustLoop(walk, true);
    REQUIRE(res.adjusted_vertices.size() == 4);
    REQUIRE(Near(res.closure_error_m, 0.40, 1e-3));
    REQUIRE(Near(res.adjusted_vertices[0].x, 0.0, 1e-6));
    REQUIRE(Near(res.adjusted_vertices[1].x, 10.0, 0.02));
    REQUIRE(Near(res.adjusted_vertices[2].x, 10.0, 0.02));
    REQUIRE(Near(res.adjusted_vertices[3].x, 0.0, 0.02));
    std::cout << "[PASS] Bowditch Loop Closure (error=" << res.closure_error_m << " m)\n";
}

void TestTinExactConeOnSlopedGround() {
    // Exact cone: radius R = 3.0 m, height H = 2.4 m on sloped ground z_base = 0.10*x - 0.06*y + 0.5
    // Analytical volume = (1/3) * pi * R^2 * H = 22.6195 m^3
    constexpr double R = 3.0;
    constexpr double H = 2.4;
    auto z_base = [](double x, double y) { return 0.10 * x - 0.06 * y + 0.50; };

    std::vector<Vec3> perim;
    constexpr int N = 24;
    for (int i = 0; i < N; ++i) {
        const double ang = (2.0 * 3.14159265358979323846 * i) / N;
        const double x = R * std::cos(ang);
        const double y = R * std::sin(ang);
        perim.push_back(Vec3{x, y, z_base(x, y)});
    }

    std::vector<WeightedPoint3D> surf;
    // Dense cone surface points + 1 gross sky outlier (must be rejected by slope/SOR filter)
    for (int r_step = 0; r_step <= 10; ++r_step) {
        const double r = (R * 0.94) * (static_cast<double>(r_step) / 10.0);
        const int a_steps = (r_step == 0) ? 1 : (6 * r_step);
        for (int a = 0; a < a_steps; ++a) {
            const double ang = (2.0 * 3.14159265358979323846 * a) / a_steps;
            const double x = r * std::cos(ang);
            const double y = r * std::sin(ang);
            const double h = H * (1.0 - r / R);
            surf.push_back(WeightedPoint3D{x, y, z_base(x, y) + h, 1.0f});
        }
    }
    surf.push_back(WeightedPoint3D{0.5, 0.5, z_base(0.5, 0.5) + 9.5, 0.5f});  // outlier

    TinSolveOptions opts;
    opts.material_repose_angle_deg = 40.0;
    const auto res = TinDelaunaySolver::SolveFreeStockpile(perim, surf, opts);
    REQUIRE(res.valid);
    const double expected_vol = (3.14159265358979323846 * R * R * H) / 3.0;
    const double rel_err = std::fabs(res.volume_m3 - expected_vol) / expected_vol;
    std::cout << "[PASS] TIN Cone on Sloped Ground: got=" << res.volume_m3
              << " m3, expected=" << expected_vol << " m3 (err=" << (rel_err * 100.0)
              << "%, slope=" << res.base_slope_deg << " deg)\n";
    REQUIRE(rel_err < 0.035);  // < 3.5% error on 24-gon discretization
    REQUIRE(Near(res.base_slope_deg, std::atan(std::hypot(0.10, 0.06)) * 180.0 / 3.14159265, 0.5));
}

void TestConcaveLoaderBiteExclusion() {
    // L-shaped (concave) flat-top prism: 4x4 square minus 2x2 corner -> exact base area = 12.0 m^2
    std::vector<Vec2> poly{
        {0.0, 0.0}, {4.0, 0.0}, {4.0, 2.0}, {2.0, 2.0}, {2.0, 4.0}, {0.0, 4.0}
    };
    std::vector<Vec3> b_xyh;
    for (const auto& p : poly) {
        b_xyh.push_back(Vec3{p.x, p.y, 1.5});  // uniform height 1.5 m -> exact V = 18.0 m^3
    }
    std::vector<Vec3> interior{{1.0, 1.0, 1.5}, {3.0, 1.0, 1.5}, {1.0, 3.0, 1.5}};
    BasePlane flat{};
    const auto res = TinDelaunaySolver::SolveTriangulatedSurface(
        poly, b_xyh, interior, flat, 0.0, 16.0, 36.0);
    REQUIRE(res.valid);
    std::cout << "[PASS] Concave Polygon Exclusion: area=" << res.base_area_m2
              << " m2 (exp 12), vol=" << res.volume_m3 << " m3 (exp 18)\n";
    REQUIRE(Near(res.base_area_m2, 12.0, 0.05));
    REQUIRE(Near(res.volume_m3, 18.0, 0.1));
}

void TestMonocularDepthRansacAlignment() {
    // True inverse metric depth 1/Z = 0.025 * rel + 0.08 with 25% gross outliers
    std::vector<double> rel;
    std::vector<double> met;
    for (int i = 0; i < 40; ++i) {
        const double d_rel = 4.0 + i * 0.6;
        const double true_inv_z = 0.025 * d_rel + 0.08;
        double true_z = 1.0 / true_inv_z;
        if (i % 4 == 0) {
            true_z += 4.5;  // gross outlier
        }
        rel.push_back(d_rel);
        met.push_back(true_z);
    }
    const auto fit = PlaneFitter::AlignMonocularDepthRansac(rel, met);
    REQUIRE(fit.valid);
    REQUIRE(fit.inlier_count >= 28);
    REQUIRE(Near(fit.scale_a, 0.025, 0.002));
    REQUIRE(Near(fit.shift_b, 0.08, 0.01));
    std::cout << "[PASS] Monocular Depth RANSAC: a=" << fit.scale_a
              << " b=" << fit.shift_b << " inliers=" << fit.inlier_count << "\n";
}

void TestBunkerCellAndAutoClassifier() {
    // 3-wall bunker 6m wide x 8m deep, filled uniformly to 2.0m back -> 0m at front (wedge = 6*8*2/2 = 48 m^3)
    BunkerDefinition def{.wall_count = 3, .width_m = 6.0, .depth_m = 8.0, .wall_height_m = 2.5, .repose_angle_deg = 36.0};
    BunkerRapidProfile prof{
        .back_left_h_m = 2.0, .back_center_h_m = 2.0, .back_right_h_m = 2.0,
        .mid_left_h_m = 1.0, .mid_center_h_m = 1.0, .mid_right_h_m = 1.0,
        .toe_from_back_left_m = 8.0, .toe_from_back_center_m = 8.0, .toe_from_back_right_m = 8.0
    };
    const auto b_res = BunkerCellSolver::SolveFromRapidProfile(def, prof);
    REQUIRE(b_res.valid);
    std::cout << "[PASS] 3-Wall Bunker Wedge: vol=" << b_res.volume_m3 << " m3 (exp ~48)\n";
    REQUIRE(Near(b_res.volume_m3, 48.0, 2.5));

    // Optical inclinometer check: 10 m away, base at -8 deg, peak at +22 deg -> 10*(tan22 - tan-8) = 5.446 m
    const double h_inc = GeometricAndClassifier::ComputeInclinometerHeight(10.0, -8.0, 22.0);
    REQUIRE(Near(h_inc, 5.4457, 0.02));

    // Neuro-Geometric Auto-Classifier tests
    SceneClassifierInput box3{};
    box3.wall_left_ratio = 0.25f;
    box3.wall_center_ratio = 0.30f;
    box3.wall_right_ratio = 0.22f;
    box3.ar_vertical_planes = 3;
    box3.ar_orthogonal_walls = true;
    const auto c_box = GeometricAndClassifier::ClassifyScene(box3);
    REQUIRE(c_box.stockpile_type == StockpileType::kBunker3Wall);
    REQUIRE(c_box.recommended_tool == RecommendedTool::kBunkerCellScan);

    SceneClassifierInput giant{};
    giant.sky_ratio = 0.35f;
    giant.estimated_height_m = 6.2f;
    const auto c_giant = GeometricAndClassifier::ClassifyScene(giant);
    REQUIRE(c_giant.stockpile_type == StockpileType::kLargeStockpile);
    REQUIRE(c_giant.recommended_tool == RecommendedTool::kLargePileHybrid);

    SceneClassifierInput bite{};
    bite.sky_ratio = 0.30f;
    bite.estimated_width_m = 5.0f;
    bite.estimated_length_m = 6.0f;
    bite.estimated_height_m = 2.2f;
    bite.concavity_ratio = 0.22f;
    const auto c_bite = GeometricAndClassifier::ClassifyScene(bite);
    REQUIRE(c_bite.stockpile_type == StockpileType::kFreeIrregular);
    REQUIRE(c_bite.recommended_tool == RecommendedTool::kSmartTin3D);

    std::cout << "[PASS] Optical Inclinometer & Neuro-Geometric Auto-Classifier\n";
}

void Test2OptAndBunkerEnhancements() {
    // 1. Crossed figure-8 square (0,0)->(4,4)->(4,0)->(0,4) must untangle to simple 4x4 square (area = 16 m^2)
    std::vector<Vec3> crossed{{0.0, 0.0, 0.0}, {4.0, 4.0, 0.0}, {4.0, 0.0, 0.0}, {0.0, 4.0, 0.0}};
    const bool fixed = BowditchClosure::UntangleSelfIntersections2Opt(crossed);
    REQUIRE(fixed);
    BowditchClosure::EnsureCounterClockwise(crossed);
    std::vector<Vec2> sq2d;
    for (const auto& p : crossed) sq2d.push_back(Vec2{p.x, p.y});
    REQUIRE(Near(BowditchClosure::SignedPolygonArea2D(sq2d), 16.0, 1e-4));

    // Valid concave L-shape must NOT be modified by 2-opt
    std::vector<Vec3> concave_l{
        {0.0, 0.0, 0.0}, {4.0, 0.0, 0.0}, {4.0, 2.0, 0.0},
        {2.0, 2.0, 0.0}, {2.0, 4.0, 0.0}, {0.0, 4.0, 0.0}
    };
    REQUIRE(!BowditchClosure::UntangleSelfIntersections2Opt(concave_l));

    // 2. Bunker rapid profile front spillover beyond depth_m must increase volume
    BunkerDefinition def{.wall_count = 3, .width_m = 6.0, .depth_m = 8.0, .wall_height_m = 2.5, .repose_angle_deg = 36.0};
    BunkerRapidProfile flush{
        .back_left_h_m = 2.0, .back_center_h_m = 2.0, .back_right_h_m = 2.0,
        .mid_left_h_m = 1.0, .mid_center_h_m = 1.0, .mid_right_h_m = 1.0,
        .toe_from_back_left_m = 8.0, .toe_from_back_center_m = 8.0, .toe_from_back_right_m = 8.0
    };
    BunkerRapidProfile spilled = flush;
    spilled.toe_from_back_left_m = 9.2;
    spilled.toe_from_back_center_m = 9.5;
    spilled.toe_from_back_right_m = 9.2;
    const auto v_flush = BunkerCellSolver::SolveFromRapidProfile(def, flush);
    const auto v_spill = BunkerCellSolver::SolveFromRapidProfile(def, spilled);
    REQUIRE(v_spill.volume_m3 > v_flush.volume_m3 + 3.0);

    // 3. Bunker 3D local point cloud with occluded back-wall base (points observed only for y >= 0.8 m)
    std::vector<WeightedPoint3D> cloud;
    for (int iy = 2; iy < 16; ++iy) {
        const double y = 8.0 * (static_cast<double>(iy) + 0.5) / 16.0;
        const double h = 2.0 * (1.0 - y / 8.0);
        for (int ix = 0; ix < 14; ++ix) {
            const double x = 6.0 * (static_cast<double>(ix) + 0.5) / 14.0;
            cloud.push_back(WeightedPoint3D{x, y, h, 1.0f});
        }
    }
    const auto pc_res = BunkerCellSolver::SolveFromLocalPointCloud(def, cloud);
    REQUIRE(pc_res.valid);
    REQUIRE(pc_res.volume_m3 > 42.0 && pc_res.volume_m3 < 53.0);
    std::cout << "[PASS] 2-Opt Untangler, Bunker Spillover & Occluded Back-Wall Extrapolation (vol="
              << pc_res.volume_m3 << " m3)\n";
}

}  // namespace

int main() {
    TestBowditchLoopClosure();
    TestTinExactConeOnSlopedGround();
    TestConcaveLoaderBiteExclusion();
    TestMonocularDepthRansacAlignment();
    TestBunkerCellAndAutoClassifier();
    Test2OptAndBunkerEnhancements();
    std::cout << "ALL C++20 ACOPIOSCAN GEOMETRY TESTS PASSED!\n";
    return 0;
}
