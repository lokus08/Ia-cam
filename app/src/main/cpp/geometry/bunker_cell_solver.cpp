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
    const double h_max_cap = std::max(0.5, def.wall_height_m * 1.55);
    const double max_spill_d = d + 2.0;  // Allow realistic front toe spillover outside box opening

    auto clamp_h = [&](double h) noexcept -> double { return std::clamp(h, 0.0, h_max_cap); };
    auto clamp_toe = [&](double t) noexcept -> double { return std::clamp(t, 0.15, max_spill_d); };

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

    const bool has_left_wall = (def.wall_count >= 2);
    const bool has_right_wall = (def.wall_count >= 3);

    // Side edges only hold non-zero vertical elevation where a physical retaining wall exists (y <= d)
    const double mid_y_l = 0.5 * toe_l;
    const double mid_y_r = 0.5 * toe_r;
    const double wall_factor_mid_l = (!has_left_wall) ? 0.0 : ((mid_y_l <= d) ? 1.0 : std::max(0.0, 1.0 - (mid_y_l - d)));
    const double wall_factor_mid_r = (!has_right_wall) ? 0.0 : ((mid_y_r <= d) ? 1.0 : std::max(0.0, 1.0 - (mid_y_r - d)));

    const double bl_edge = has_left_wall ? bl : 0.0;
    const double br_edge = has_right_wall ? br : 0.0;
    const double ml_edge = ml * wall_factor_mid_l;
    const double mr_edge = mr * wall_factor_mid_r;

    // Build closed CCW polygon of the occupied footprint inside/front of the bunker
    std::vector<Vec2> poly{
        Vec2{0.0, 0.0},
        Vec2{0.5 * w, 0.0},
        Vec2{w, 0.0},
        Vec2{w, mid_y_r},
        Vec2{w, toe_r},
        Vec2{0.5 * w, toe_c},
        Vec2{0.0, toe_l},
        Vec2{0.0, mid_y_l},
    };

    std::vector<Vec3> boundary_xy_h{
        Vec3{0.0, 0.0, bl_edge},
        Vec3{0.5 * w, 0.0, bc},
        Vec3{w, 0.0, br_edge},
        Vec3{w, mid_y_r, mr_edge},
        Vec3{w, toe_r, 0.0},
        Vec3{0.5 * w, toe_c, 0.0},
        Vec3{0.0, toe_l, 0.0},
        Vec3{0.0, mid_y_l, ml_edge},
    };

    // Exact piecewise-bilinear interior control points across back (0.0) -> mid (0.5) -> front toe (1.0)
    // Note: interior quarter-columns use the user's measured profile heights (bl/ml, br/mr) even when
    // an outer side has no wall (where the outer boundary tapers down to 0 on the floor).
    const double b_q1 = 0.5 * ((has_left_wall ? bl : 0.5 * bl) + bc);
    const double b_q3 = 0.5 * ((has_right_wall ? br : 0.5 * br) + bc);
    const double m_q1 = 0.5 * ((has_left_wall ? ml : 0.6 * ml) + mc);
    const double m_q3 = 0.5 * ((has_right_wall ? mr : 0.6 * mr) + mc);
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
    const double max_y_domain = d + 1.5;  // Allow front spillover beyond opening
    const double h_cap = std::max(0.5, def.wall_height_m * 1.55);

    const int nx = 14;
    const int ny = 16;
    const double cell_x = w / nx;
    const double cell_y = max_y_domain / ny;

    std::unordered_map<int, std::vector<double>> bins;
    double max_y_occupied = 0.3;

    for (const auto& p : local_points) {
        if (!std::isfinite(p.x) || !std::isfinite(p.y) || !std::isfinite(p.z)) {
            continue;
        }
        if (p.x < -0.08 || p.x > w + 0.08 || p.y < -0.15 || p.y > max_y_domain) {
            continue;
        }
        if (p.z < -0.15 || p.z > h_cap) {
            continue;
        }
        const double h = std::clamp(p.z, 0.0, h_cap);
        const double cx = std::clamp(p.x, 0.0, w);
        const double cy = std::clamp(p.y, 0.0, max_y_domain);
        if (h > 0.07) {
            max_y_occupied = std::max(max_y_occupied, cy);
        }

        const int ix = std::clamp(static_cast<int>(cx / cell_x), 0, nx - 1);
        const int iy = std::clamp(static_cast<int>(cy / cell_y), 0, ny - 1);
        bins[iy * nx + ix].push_back(h);
    }

    // Compute median grid cell heights (-1 if unobserved)
    std::vector<double> grid_med(static_cast<std::size_t>(nx * ny), -1.0);
    std::vector<Vec3> interior;
    interior.reserve(bins.size());

    for (auto& kv : bins) {
        auto& hs = kv.second;
        if (hs.empty()) continue;
        std::sort(hs.begin(), hs.end());
        const double med_h = hs[hs.size() / 2];
        grid_med[static_cast<std::size_t>(kv.first)] = med_h;

        const int ix = kv.first % nx;
        const int iy = kv.first / nx;
        const double px = (static_cast<double>(ix) + 0.5) * cell_x;
        const double py = (static_cast<double>(iy) + 0.5) * cell_y;
        if (py < max_y_occupied - 0.04 && px > 0.04 && px < w - 0.04 && py > 0.04) {
            interior.push_back(Vec3{px, py, med_h});
        }
    }

    if (interior.empty()) {
        BunkerRapidProfile fallback{};
        return SolveFromRapidProfile(def, fallback);
    }

    // Helper: extrapolate retained wall height even when back/side wall base is occluded by front crest
    auto estimate_back_wall_h = [&](int col) -> double {
        // Search nearest observed row from y=0 forward in this column (or adjacent columns)
        for (int r = 0; r < ny; ++r) {
            for (int dc : {0, -1, 1, -2, 2}) {
                const int c = col + dc;
                if (c >= 0 && c < nx) {
                    const double v = grid_med[static_cast<std::size_t>(r * nx + c)];
                    if (v >= 0.0) return v;
                }
            }
        }
        return 0.0;
    };

    auto estimate_side_wall_h = [&](int row, bool left_side, double y_m) -> double {
        if (y_m > d + 0.05) return 0.0;  // Beyond physical side wall end
        for (int step = 0; step < nx / 2; ++step) {
            const int c = left_side ? step : (nx - 1 - step);
            for (int dr : {0, -1, 1}) {
                const int r = row + dr;
                if (r >= 0 && r < ny) {
                    const double v = grid_med[static_cast<std::size_t>(r * nx + c)];
                    if (v >= 0.0) return v;
                }
            }
        }
        return 0.0;
    };

    const double occ_d = std::clamp(max_y_occupied + 0.5 * cell_y, 0.4, max_y_domain);
    std::vector<Vec2> poly;
    std::vector<Vec3> boundary_xy_h;

    const int segs = 8;
    // Back wall (y = 0, x: 0 -> w)
    for (int i = 0; i < segs; ++i) {
        const double x = (static_cast<double>(i) / segs) * w;
        const int bx = std::clamp(static_cast<int>(x / cell_x), 0, nx - 1);
        double bh = estimate_back_wall_h(bx);
        if (i == 0 && def.wall_count < 2) bh = 0.0;
        poly.push_back(Vec2{x, 0.0});
        boundary_xy_h.push_back(Vec3{x, 0.0, bh});
    }
    // Right side (x = w, y: 0 -> occ_d)
    for (int i = 0; i < segs; ++i) {
        const double y = (static_cast<double>(i) / segs) * occ_d;
        const int by = std::clamp(static_cast<int>(y / cell_y), 0, ny - 1);
        const double rh = (def.wall_count >= 3) ? estimate_side_wall_h(by, false, y) : 0.0;
        poly.push_back(Vec2{w, y});
        boundary_xy_h.push_back(Vec3{w, y, rh});
    }
    // Front opening toe (y = occ_d, x: w -> 0) -> height 0 on floor
    for (int i = 0; i < segs; ++i) {
        const double x = w * (1.0 - static_cast<double>(i) / segs);
        poly.push_back(Vec2{x, occ_d});
        boundary_xy_h.push_back(Vec3{x, occ_d, 0.0});
    }
    // Left side (x = 0, y: occ_d -> 0)
    for (int i = 0; i < segs; ++i) {
        const double y = occ_d * (1.0 - static_cast<double>(i) / segs);
        const int by = std::clamp(static_cast<int>(y / cell_y), 0, ny - 1);
        const double lh = (def.wall_count >= 2) ? estimate_side_wall_h(by, true, y) : 0.0;
        poly.push_back(Vec2{0.0, y});
        boundary_xy_h.push_back(Vec3{0.0, y, lh});
    }

    const double perim = 2.0 * (w + occ_d);
    BasePlane floor_plane{};
    return TinDelaunaySolver::SolveTriangulatedSurface(
        poly, boundary_xy_h, interior, floor_plane, 0.0, perim, def.repose_angle_deg);
}

}  // namespace acopio::geom
