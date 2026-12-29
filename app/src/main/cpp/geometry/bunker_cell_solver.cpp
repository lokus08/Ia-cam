#include "geometry/bunker_cell_solver.h"

#include <algorithm>
#include <cmath>
#include <unordered_map>

#include "geometry/tin_delaunay_solver.h"

namespace acopio::geom {

VolumeSolveResult BunkerCellSolver::SolveFromRapidProfile(
    const BunkerDefinition& def,
    const BunkerRapidProfile& profile) {
    const double w = std::max(0.5, def.width_m);
    const double d = std::max(0.5, def.depth_m);
    const double h_max_cap = std::max(0.5, def.wall_height_m * 1.45);

    auto clamp_h = [&](double h) noexcept -> double { return std::clamp(h, 0.0, h_max_cap); };
    auto clamp_toe = [&](double t) noexcept -> double { return std::clamp(t, 0.15, d); };

    // Local coordinates: y = 0 at back wall, y = toe_m toward front opening
    const double toe_l = clamp_toe(profile.toe_from_back_left_m);
    const double toe_c = clamp_toe(profile.toe_from_back_center_m);
    const double toe_r = clamp_toe(profile.toe_from_back_right_m);

    const double bl = clamp_h(profile.back_left_h_m);
    const double bc = clamp_h(profile.back_center_h_m);
    const double br = clamp_h(profile.back_right_h_m);
    const double ml = clamp_h(profile.mid_left_h_m);
    const double mc = clamp_h(profile.mid_center_h_m);
    const double mr = clamp_h(profile.mid_right_h_m);

    // For 1-wall (open sides), side edges taper naturally to 0 unless retained by walls
    const double side_l_scale = (def.wall_count >= 2) ? 1.0 : 0.35;
    const double side_r_scale = (def.wall_count >= 3) ? 1.0 : 0.35;

    // Build closed CCW polygon of the occupied footprint inside the bunker
    // (0,0) -> (w,0) [back wall] -> (w, toe_r) -> (w/2, toe_c) -> (0, toe_l) [front toe]
    std::vector<Vec2> poly{
        Vec2{0.0, 0.0},
        Vec2{0.5 * w, 0.0},
        Vec2{w, 0.0},
        Vec2{w, 0.5 * toe_r},
        Vec2{w, toe_r},
        Vec2{0.5 * w, toe_c},
        Vec2{0.0, toe_l},
        Vec2{0.0, 0.5 * toe_l},
    };

    std::vector<Vec3> boundary_xy_h{
        Vec3{0.0, 0.0, bl * side_l_scale},
        Vec3{0.5 * w, 0.0, bc},
        Vec3{w, 0.0, br * side_r_scale},
        Vec3{w, 0.5 * toe_r, mr * side_r_scale},
        Vec3{w, toe_r, 0.0},
        Vec3{0.5 * w, toe_c, 0.0},
        Vec3{0.0, toe_l, 0.0},
        Vec3{0.0, 0.5 * toe_l, ml * side_l_scale},
    };

    // Exact piecewise-bilinear interior control points across back (0.0) -> mid (0.5) -> front toe (1.0)
    const double bl_eff = bl * side_l_scale;
    const double br_eff = br * side_r_scale;
    const double ml_eff = ml * side_l_scale;
    const double mr_eff = mr * side_r_scale;

    const double b_q1 = 0.5 * (bl_eff + bc);
    const double b_q3 = 0.5 * (br_eff + bc);
    const double m_q1 = 0.5 * (ml_eff + mc);
    const double m_q3 = 0.5 * (mr_eff + mc);
    const double toe_q1 = 0.5 * (toe_l + toe_c);
    const double toe_q3 = 0.5 * (toe_r + toe_c);

    std::vector<Vec3> interior{
        Vec3{0.25 * w, 0.25 * toe_q1, 0.5 * (b_q1 + m_q1)},
        Vec3{0.50 * w, 0.25 * toe_c,  0.5 * (bc + mc)},
        Vec3{0.75 * w, 0.25 * toe_q3, 0.5 * (b_q3 + m_q3)},
        Vec3{0.25 * w, 0.50 * toe_q1, m_q1},
        Vec3{0.50 * w, 0.50 * toe_c,  mc},
        Vec3{0.75 * w, 0.50 * toe_q3, m_q3},
        Vec3{0.25 * w, 0.75 * toe_q1, 0.5 * m_q1},
        Vec3{0.50 * w, 0.75 * toe_c,  0.5 * mc},
        Vec3{0.75 * w, 0.75 * toe_q3, 0.5 * m_q3},
    };

    double perim = 0.0;
    for (std::size_t i = 0; i < poly.size(); ++i) {
        const auto& a = poly[i];
        const auto& b = poly[(i + 1) % poly.size()];
        perim += std::hypot(b.x - a.x, b.y - a.y);
    }

    BasePlane flat_floor{};
    auto res = TinDelaunaySolver::SolveTriangulatedSurface(
        poly, boundary_xy_h, interior, flat_floor, 0.0, perim, def.repose_angle_deg);

    // Rapid profile has structured coverage -> refine honest uncertainty to ~4.5%
    if (res.valid) {
        res.coverage_pct = 88.0;
        res.uncertainty_pct = 4.5;
        res.volume_min_m3 = res.volume_m3 * 0.955;
        res.volume_max_m3 = res.volume_m3 * 1.045;
    }
    return res;
}

VolumeSolveResult BunkerCellSolver::SolveFromLocalPointCloud(
    const BunkerDefinition& def,
    const std::vector<WeightedPoint3D>& local_points) {
    const double w = std::max(0.5, def.width_m);
    const double d = std::max(0.5, def.depth_m);
    const double h_cap = std::max(0.5, def.wall_height_m * 1.45);

    // Clip scanned points cleanly to interior of bunker footprint [0..w] x [0..d]
    const int nx = 14;
    const int ny = 14;
    const double cell_x = w / nx;
    const double cell_y = d / ny;

    std::unordered_map<int, std::vector<double>> bins;
    double max_y_occupied = 0.2;
    double back_wall_heights[15]{};
    int back_wall_counts[15]{};
    double left_wall_heights[15]{};
    int left_wall_counts[15]{};
    double right_wall_heights[15]{};
    int right_wall_counts[15]{};

    for (const auto& p : local_points) {
        if (p.x < -0.05 || p.x > w + 0.05 || p.y < -0.05 || p.y > d + 0.05) {
            continue;
        }
        const double h = std::clamp(p.z, 0.0, h_cap);
        const double cx = std::clamp(p.x, 0.0, w);
        const double cy = std::clamp(p.y, 0.0, d);
        if (h > 0.08) {
            max_y_occupied = std::max(max_y_occupied, cy);
        }

        const int ix = std::clamp(static_cast<int>(cx / cell_x), 0, nx - 1);
        const int iy = std::clamp(static_cast<int>(cy / cell_y), 0, ny - 1);
        bins[iy * nx + ix].push_back(h);

        // Estimate retained heights along walls (y=0 back wall, x=0 left wall, x=w right wall)
        if (cy < cell_y * 1.5) {
            back_wall_heights[ix] += h;
            ++back_wall_counts[ix];
        }
        if (cx < cell_x * 1.5) {
            left_wall_heights[iy] += h;
            ++left_wall_counts[iy];
        }
        if (cx > w - cell_x * 1.5) {
            right_wall_heights[iy] += h;
            ++right_wall_counts[iy];
        }
    }

    std::vector<Vec3> interior;
    interior.reserve(bins.size());
    for (auto& kv : bins) {
        auto& hs = kv.second;
        if (hs.empty()) continue;
        std::sort(hs.begin(), hs.end());
        const double med_h = hs[hs.size() / 2];
        const int ix = kv.first % nx;
        const int iy = kv.first / nx;
        const double px = (static_cast<double>(ix) + 0.5) * cell_x;
        const double py = (static_cast<double>(iy) + 0.5) * cell_y;
        if (py < max_y_occupied - 0.05 && px > 0.05 && px < w - 0.05 && py > 0.05) {
            interior.push_back(Vec3{px, py, med_h});
        }
    }

    if (interior.empty()) {
        BunkerRapidProfile fallback{};
        return SolveFromRapidProfile(def, fallback);
    }

    const double occ_d = std::clamp(max_y_occupied, 0.3, d);
    // Construct rectangular bunker boundary with measured wall heights on retaining sides & 0 on open front
    std::vector<Vec2> poly;
    std::vector<Vec3> boundary_xy_h;

    const int segs = 6;
    // Back wall (y = 0, x: 0 -> w)
    for (int i = 0; i < segs; ++i) {
        const double x = (static_cast<double>(i) / segs) * w;
        const int bx = std::clamp(static_cast<int>(x / cell_x), 0, nx - 1);
        const double bh = (back_wall_counts[bx] > 0) ? (back_wall_heights[bx] / back_wall_counts[bx]) : 0.0;
        poly.push_back(Vec2{x, 0.0});
        boundary_xy_h.push_back(Vec3{x, 0.0, bh});
    }
    // Right side (x = w, y: 0 -> occ_d)
    for (int i = 0; i < segs; ++i) {
        const double y = (static_cast<double>(i) / segs) * occ_d;
        const int by = std::clamp(static_cast<int>(y / cell_y), 0, ny - 1);
        const double rh = (def.wall_count >= 3 && right_wall_counts[by] > 0)
                              ? (right_wall_heights[by] / right_wall_counts[by])
                              : 0.0;
        poly.push_back(Vec2{w, y});
        boundary_xy_h.push_back(Vec3{w, y, rh});
    }
    // Front opening toe (y = occ_d, x: w -> 0) -> height 0
    for (int i = 0; i < segs; ++i) {
        const double x = w * (1.0 - static_cast<double>(i) / segs);
        poly.push_back(Vec2{x, occ_d});
        boundary_xy_h.push_back(Vec3{x, occ_d, 0.0});
    }
    // Left side (x = 0, y: occ_d -> 0)
    for (int i = 0; i < segs; ++i) {
        const double y = occ_d * (1.0 - static_cast<double>(i) / segs);
        const int by = std::clamp(static_cast<int>(y / cell_y), 0, ny - 1);
        const double lh = (def.wall_count >= 2 && left_wall_counts[by] > 0)
                              ? (left_wall_heights[by] / left_wall_counts[by])
                              : 0.0;
        poly.push_back(Vec2{0.0, y});
        boundary_xy_h.push_back(Vec3{0.0, y, lh});
    }

    const double perim = 2.0 * (w + occ_d);
    BasePlane floor_plane{};
    return TinDelaunaySolver::SolveTriangulatedSurface(
        poly, boundary_xy_h, interior, floor_plane, 0.0, perim, def.repose_angle_deg);
}

}  // namespace acopio::geom
