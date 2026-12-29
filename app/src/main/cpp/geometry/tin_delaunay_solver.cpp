#include "geometry/tin_delaunay_solver.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <unordered_map>

#include "geometry/bowditch_closure.h"
#include "geometry/plane_fitter.h"

namespace acopio::geom {

namespace {

constexpr double kPi = 3.14159265358979323846;

double Cross2D(const Vec2& a, const Vec2& b, const Vec2& c) noexcept {
    return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
}

double DistPointToSegment2D(const Vec2& p, const Vec2& a, const Vec2& b) noexcept {
    const double dx = b.x - a.x;
    const double dy = b.y - a.y;
    const double len2 = dx * dx + dy * dy;
    if (len2 < 1e-12) {
        return std::hypot(p.x - a.x, p.y - a.y);
    }
    const double t = std::clamp(((p.x - a.x) * dx + (p.y - a.y) * dy) / len2, 0.0, 1.0);
    return std::hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
}

double DistToPolygonBoundary2D(const Vec2& p, const std::vector<Vec2>& poly) noexcept {
    double best = std::numeric_limits<double>::max();
    const std::size_t n = poly.size();
    for (std::size_t i = 0; i < n; ++i) {
        best = std::min(best, DistPointToSegment2D(p, poly[i], poly[(i + 1) % n]));
    }
    return best;
}

bool SegmentsProperlyIntersect(const Vec2& a, const Vec2& b, const Vec2& c, const Vec2& d) noexcept {
    const double c1 = Cross2D(a, b, c);
    const double c2 = Cross2D(a, b, d);
    const double c3 = Cross2D(c, d, a);
    const double c4 = Cross2D(c, d, b);
    constexpr double kEps = 1e-9;
    return ((c1 > kEps && c2 < -kEps) || (c1 < -kEps && c2 > kEps)) &&
           ((c3 > kEps && c4 < -kEps) || (c3 < -kEps && c4 > kEps));
}

struct Circumcircle {
    double cx{0.0};
    double cy{0.0};
    double r2{0.0};
    bool valid{false};
};

Circumcircle ComputeCircumcircle(const Vec2& a, const Vec2& b, const Vec2& c) noexcept {
    Circumcircle cc;
    const double ax = a.x, ay = a.y;
    const double bx = b.x, by = b.y;
    const double cx = c.x, cy = c.y;

    const double d = 2.0 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by));
    if (std::fabs(d) < 1e-12) {
        return cc;
    }
    const double a2 = ax * ax + ay * ay;
    const double b2 = bx * bx + by * by;
    const double c2 = cx * cx + cy * cy;

    cc.cx = (a2 * (by - cy) + b2 * (cy - ay) + c2 * (ay - by)) / d;
    cc.cy = (a2 * (cx - bx) + b2 * (ax - cx) + c2 * (bx - ax)) / d;
    const double dx = ax - cc.cx;
    const double dy = ay - cc.cy;
    cc.r2 = dx * dx + dy * dy;
    cc.valid = true;
    return cc;
}

struct BwTriangle {
    int i0;
    int i1;
    int i2;
    Circumcircle cc;
};

/**
 * Exact Bowyer-Watson 2D Delaunay Triangulation + Iterative Constrained Edge Flipping.
 * Returns triangle indices referencing `pts` (indices `0 .. n_orig - 1`).
 */
std::vector<TriIndex> BuildConstrainedDelaunay2D(
    const std::vector<Vec2>& pts,
    const std::vector<std::pair<int, int>>& constrained_edges) {
    const int n = static_cast<int>(pts.size());
    if (n < 3) {
        return {};
    }

    double min_x = pts[0].x, max_x = pts[0].x;
    double min_y = pts[0].y, max_y = pts[0].y;
    for (const auto& p : pts) {
        min_x = std::min(min_x, p.x);
        max_x = std::max(max_x, p.x);
        min_y = std::min(min_y, p.y);
        max_y = std::max(max_y, p.y);
    }
    const double dx = std::max(1.0, max_x - min_x);
    const double dy = std::max(1.0, max_y - min_y);
    const double delta = std::max(dx, dy) * 20.0;
    const double mid_x = 0.5 * (min_x + max_x);
    const double mid_y = 0.5 * (min_y + max_y);

    // Super-triangle vertices appended at n, n+1, n+2
    std::vector<Vec2> work = pts;
    work.push_back(Vec2{mid_x - delta, mid_y - delta});
    work.push_back(Vec2{mid_x + delta, mid_y - delta});
    work.push_back(Vec2{mid_x, mid_y + delta});

    std::vector<BwTriangle> tris;
    tris.reserve(static_cast<std::size_t>(n) * 3);
    tris.push_back(BwTriangle{
        n, n + 1, n + 2, ComputeCircumcircle(work[n], work[n + 1], work[n + 2])});

    std::vector<std::pair<int, int>> poly_edges;
    std::vector<bool> is_bad;

    for (int p_idx = 0; p_idx < n; ++p_idx) {
        const Vec2& p = work[static_cast<std::size_t>(p_idx)];
        poly_edges.clear();
        is_bad.assign(tris.size(), false);

        for (std::size_t t = 0; t < tris.size(); ++t) {
            const auto& tri = tris[t];
            if (!tri.cc.valid) {
                continue;
            }
            const double ddx = p.x - tri.cc.cx;
            const double ddy = p.y - tri.cc.cy;
            if (ddx * ddx + ddy * ddy <= tri.cc.r2 + 1e-10) {
                is_bad[t] = true;
            }
        }

        auto add_or_cancel_edge = [&](int u, int v) {
            for (auto it = poly_edges.begin(); it != poly_edges.end(); ++it) {
                if ((it->first == u && it->second == v) || (it->first == v && it->second == u)) {
                    poly_edges.erase(it);
                    return;
                }
            }
            poly_edges.emplace_back(u, v);
        };

        std::vector<BwTriangle> next_tris;
        next_tris.reserve(tris.size() + 8);
        for (std::size_t t = 0; t < tris.size(); ++t) {
            if (is_bad[t]) {
                add_or_cancel_edge(tris[t].i0, tris[t].i1);
                add_or_cancel_edge(tris[t].i1, tris[t].i2);
                add_or_cancel_edge(tris[t].i2, tris[t].i0);
            } else {
                next_tris.push_back(tris[t]);
            }
        }

        for (const auto& edge : poly_edges) {
            int a = edge.first;
            int b = edge.second;
            int c = p_idx;
            if (Cross2D(work[static_cast<std::size_t>(a)],
                        work[static_cast<std::size_t>(b)],
                        work[static_cast<std::size_t>(c)]) < 0.0) {
                std::swap(a, b);
            }
            const Circumcircle cc = ComputeCircumcircle(
                work[static_cast<std::size_t>(a)],
                work[static_cast<std::size_t>(b)],
                work[static_cast<std::size_t>(c)]);
            if (cc.valid) {
                next_tris.push_back(BwTriangle{a, b, c, cc});
            }
        }
        tris = std::move(next_tris);
    }

    // Remove triangles referencing super-triangle vertices
    std::vector<TriIndex> out;
    out.reserve(tris.size());
    for (const auto& t : tris) {
        if (t.i0 < n && t.i1 < n && t.i2 < n) {
            out.push_back(TriIndex{t.i0, t.i1, t.i2});
        }
    }

    // Constrained edge enforcement: flip diagonals intersecting any required polygon boundary edge
    auto has_edge = [&](int u, int v) -> bool {
        for (const auto& t : out) {
            const int e[3][2] = {{t.i0, t.i1}, {t.i1, t.i2}, {t.i2, t.i0}};
            for (int k = 0; k < 3; ++k) {
                if ((e[k][0] == u && e[k][1] == v) || (e[k][0] == v && e[k][1] == u)) {
                    return true;
                }
            }
        }
        return false;
    };

    for (const auto& ce : constrained_edges) {
        if (has_edge(ce.first, ce.second)) {
            continue;
        }
        const Vec2& ca = pts[static_cast<std::size_t>(ce.first)];
        const Vec2& cb = pts[static_cast<std::size_t>(ce.second)];

        for (int pass = 0; pass < 16 && !has_edge(ce.first, ce.second); ++pass) {
            bool flipped = false;
            for (std::size_t ti = 0; ti < out.size() && !flipped; ++ti) {
                const int tv[3] = {out[ti].i0, out[ti].i1, out[ti].i2};
                for (int ek = 0; ek < 3 && !flipped; ++ek) {
                    const int u = tv[ek];
                    const int v = tv[(ek + 1) % 3];
                    const int opp1 = tv[(ek + 2) % 3];
                    if (u == ce.first || u == ce.second || v == ce.first || v == ce.second) {
                        continue;
                    }
                    if (!SegmentsProperlyIntersect(
                            ca, cb, pts[static_cast<std::size_t>(u)], pts[static_cast<std::size_t>(v)])) {
                        continue;
                    }
                    // Locate adjacent triangle sharing edge (v, u)
                    for (std::size_t tj = ti + 1; tj < out.size(); ++tj) {
                        const int sv[3] = {out[tj].i0, out[tj].i1, out[tj].i2};
                        int opp2 = -1;
                        for (int sk = 0; sk < 3; ++sk) {
                            if ((sv[sk] == v && sv[(sk + 1) % 3] == u) ||
                                (sv[sk] == u && sv[(sk + 1) % 3] == v)) {
                                opp2 = sv[(sk + 2) % 3];
                                break;
                            }
                        }
                        if (opp2 < 0 || opp2 == opp1) {
                            continue;
                        }
                        // Check strict quad convexity before flipping (u, v) -> (opp1, opp2)
                        const double s1 = Cross2D(
                            pts[static_cast<std::size_t>(opp1)],
                            pts[static_cast<std::size_t>(opp2)],
                            pts[static_cast<std::size_t>(u)]);
                        const double s2 = Cross2D(
                            pts[static_cast<std::size_t>(opp1)],
                            pts[static_cast<std::size_t>(opp2)],
                            pts[static_cast<std::size_t>(v)]);
                        if (s1 * s2 < -1e-9) {
                            out[ti] = TriIndex{opp1, opp2, u};
                            if (Cross2D(pts[static_cast<std::size_t>(out[ti].i0)],
                                        pts[static_cast<std::size_t>(out[ti].i1)],
                                        pts[static_cast<std::size_t>(out[ti].i2)]) < 0.0) {
                                std::swap(out[ti].i1, out[ti].i2);
                            }
                            out[tj] = TriIndex{opp2, opp1, v};
                            if (Cross2D(pts[static_cast<std::size_t>(out[tj].i0)],
                                        pts[static_cast<std::size_t>(out[tj].i1)],
                                        pts[static_cast<std::size_t>(out[tj].i2)]) < 0.0) {
                                std::swap(out[tj].i1, out[tj].i2);
                            }
                            flipped = true;
                            break;
                        }
                    }
                }
            }
            if (!flipped) {
                break;
            }
        }
    }

    return out;
}

bool BarycentricHeight(
    const Vec2& p,
    const Vec3& v0,
    const Vec3& v1,
    const Vec3& v2,
    double& out_h) noexcept {
    const double det = (v1.y - v2.y) * (v0.x - v2.x) + (v2.x - v1.x) * (v0.y - v2.y);
    if (std::fabs(det) < 1e-12) {
        return false;
    }
    const double l0 = ((v1.y - v2.y) * (p.x - v2.x) + (v2.x - v1.x) * (p.y - v2.y)) / det;
    const double l1 = ((v2.y - v0.y) * (p.x - v2.x) + (v0.x - v2.x) * (p.y - v2.y)) / det;
    const double l2 = 1.0 - l0 - l1;
    if (l0 >= -1e-5 && l1 >= -1e-5 && l2 >= -1e-5) {
        out_h = l0 * v0.z + l1 * v1.z + l2 * v2.z;
        return true;
    }
    return false;
}

}  // namespace

VolumeSolveResult TinDelaunaySolver::SolveFreeStockpile(
    const std::vector<Vec3>& raw_perimeter,
    const std::vector<WeightedPoint3D>& surface_points,
    const TinSolveOptions& options) {
    VolumeSolveResult empty;
    if (raw_perimeter.size() < 3) {
        return empty;
    }

    // 1. Compass / Bowditch loop closure redistribution
    auto closed = BowditchClosure::AdjustLoop(
        raw_perimeter, options.last_perimeter_point_is_closing_shot);
    std::vector<Vec3> perim = std::move(closed.adjusted_vertices);
    if (perim.size() < 3) {
        return empty;
    }

    // Compute pivot centroid for optional metric scale calibration (ArUco / tape / device factor)
    Vec3 pivot{};
    for (const auto& p : perim) {
        pivot.x += p.x;
        pivot.y += p.y;
        pivot.z += p.z;
    }
    pivot.x /= static_cast<double>(perim.size());
    pivot.y /= static_cast<double>(perim.size());
    pivot.z /= static_cast<double>(perim.size());

    std::vector<WeightedPoint3D> pts = surface_points;
    if (std::fabs(options.metric_scale_factor - 1.0) > 1e-6) {
        BowditchClosure::ApplyMetricScale(perim, options.metric_scale_factor, pivot);
        BowditchClosure::ApplyMetricScale(pts, options.metric_scale_factor, pivot);
        closed.total_perimeter_m *= options.metric_scale_factor;
        closed.closure_error_m *= options.metric_scale_factor;
    }

    BowditchClosure::UntangleSelfIntersections2Opt(perim);
    BowditchClosure::EnsureCounterClockwise(perim);

    // 2. Fit inclined ground base plane z_base(x, y) = a*x + b*y + c via RANSAC + OLS
    const BasePlane base_plane = PlaneFitter::FitInclinedBasePlane(perim);

    std::vector<Vec2> poly2d;
    poly2d.reserve(perim.size());
    double min_x = perim[0].x, max_x = perim[0].x;
    double min_y = perim[0].y, max_y = perim[0].y;
    for (const auto& p : perim) {
        poly2d.push_back(Vec2{p.x, p.y});
        min_x = std::min(min_x, p.x);
        max_x = std::max(max_x, p.x);
        min_y = std::min(min_y, p.y);
        max_y = std::max(max_y, p.y);
    }

    const double span_diag = std::hypot(max_x - min_x, max_y - min_y);
    const double cell_size = std::clamp(span_diag / 26.0, 0.08, options.max_valid_cell_m);
    const double repose_rad = std::clamp(options.material_repose_angle_deg, 18.0, 60.0) * (kPi / 180.0);
    // Allow generous slope tolerance (+16 deg) for clumped/wet aggregates or bucket cuts
    const double max_physical_tan = std::tan(std::min(75.0 * kPi / 180.0, repose_rad + 16.0 * kPi / 180.0));

    // 3. Multi-View 2.5D Weighted Voxel-Median Deduplication + Physical Slope Outlier Rejection
    struct CellBin {
        std::vector<std::pair<double, double>> h_w;  // (height, weight)
        double sum_wx{0.0};
        double sum_wy{0.0};
        double sum_w{0.0};
    };
    std::unordered_map<int64_t, CellBin> voxel_bins;

    for (const auto& sp : pts) {
        if (!std::isfinite(sp.x) || !std::isfinite(sp.y) || !std::isfinite(sp.z)) {
            continue;
        }
        const Vec2 xy{sp.x, sp.y};
        if (!BowditchClosure::PointInPolygon2D(xy, poly2d)) {
            continue;
        }
        const double dist_edge = DistToPolygonBoundary2D(xy, poly2d);
        if (dist_edge < 0.04) {
            continue;  // Keep boundary clean at height 0
        }
        const double h = sp.z - base_plane.ZAt(sp.x, sp.y);
        if (h <= 0.02) {
            continue;
        }
        const double max_allowed_h = dist_edge * max_physical_tan + 0.45;
        if (h > max_allowed_h) {
            continue;  // Reject floating sky/truck/noise outlier above physical slope envelope
        }

        const int64_t gx = static_cast<int64_t>(std::floor((sp.x - min_x) / cell_size));
        const int64_t gy = static_cast<int64_t>(std::floor((sp.y - min_y) / cell_size));
        const int64_t key = (gx << 32) ^ (gy & 0xFFFFFFFFLL);
        const double w = std::max(0.05, static_cast<double>(sp.weight));

        auto& bin = voxel_bins[key];
        bin.h_w.emplace_back(h, w);
        bin.sum_wx += sp.x * w;
        bin.sum_wy += sp.y * w;
        bin.sum_w += w;
    }

    // Extract weighted median height per spatial cell (immune to single-frame depth spikes!)
    std::vector<Vec3> interior_pts;
    interior_pts.reserve(voxel_bins.size() + 4);
    for (auto& kv : voxel_bins) {
        auto& bin = kv.second;
        if (bin.h_w.empty() || bin.sum_w <= 0.0) {
            continue;
        }
        std::sort(
            bin.h_w.begin(),
            bin.h_w.end(),
            [](const auto& a, const auto& b) { return a.first < b.first; });

        double acc_w = 0.0;
        const double half_w = 0.5 * bin.sum_w;
        double med_h = bin.h_w.back().first;
        for (const auto& pair : bin.h_w) {
            acc_w += pair.second;
            if (acc_w >= half_w) {
                med_h = pair.first;
                break;
            }
        }
        interior_pts.push_back(Vec3{
            .x = bin.sum_wx / bin.sum_w,
            .y = bin.sum_wy / bin.sum_w,
            .z = med_h,
        });
    }

    // 4. Statistical Outlier Removal (SOR): discard isolated spikes far above k-nearest neighbors
    if (interior_pts.size() >= 12) {
        std::vector<Vec3> sor_filtered;
        sor_filtered.reserve(interior_pts.size());
        const double neighbor_r2 = (cell_size * 3.5) * (cell_size * 3.5);
        for (std::size_t i = 0; i < interior_pts.size(); ++i) {
            double h_sum = 0.0;
            double h_sq = 0.0;
            int nb = 0;
            for (std::size_t j = 0; j < interior_pts.size(); ++j) {
                if (i == j) continue;
                const double dx = interior_pts[i].x - interior_pts[j].x;
                const double dy = interior_pts[i].y - interior_pts[j].y;
                if (dx * dx + dy * dy <= neighbor_r2) {
                    h_sum += interior_pts[j].z;
                    h_sq += interior_pts[j].z * interior_pts[j].z;
                    ++nb;
                }
            }
            if (nb >= 3) {
                const double mean_h = h_sum / static_cast<double>(nb);
                const double var_h = std::max(0.0, (h_sq / static_cast<double>(nb)) - mean_h * mean_h);
                const double std_h = std::sqrt(var_h);
                if (std::fabs(interior_pts[i].z - mean_h) > std::max(0.45, 2.5 * std_h)) {
                    continue;
                }
            }
            sor_filtered.push_back(interior_pts[i]);
        }
        if (sor_filtered.size() >= 3) {
            interior_pts = std::move(sor_filtered);
        }
    }

    // 5. Optional Optical Inclinometer Peak Injection (for giant piles > 4.5 m where crest was unseen)
    if (options.manual_peak_height_m > 0.15) {
        // Place peak at pole of inaccessibility (deepest interior point from polygon boundary)
        Vec2 best_center{pivot.x, pivot.y};
        double best_dist = -1.0;
        constexpr int kProbe = 16;
        for (int gy = 1; gy < kProbe; ++gy) {
            for (int gx = 1; gx < kProbe; ++gx) {
                const Vec2 cand{
                    min_x + (max_x - min_x) * (static_cast<double>(gx) / kProbe),
                    min_y + (max_y - min_y) * (static_cast<double>(gy) / kProbe),
                };
                if (!BowditchClosure::PointInPolygon2D(cand, poly2d)) {
                    continue;
                }
                const double d = DistToPolygonBoundary2D(cand, poly2d);
                if (d > best_dist) {
                    best_dist = d;
                    best_center = cand;
                }
            }
        }
        interior_pts.push_back(Vec3{best_center.x, best_center.y, options.manual_peak_height_m});
    }

    // Subdivide long perimeter edges so concave boundaries remain ultra-sharp in CDT
    const double max_edge_len = std::clamp(closed.total_perimeter_m / 36.0, 0.25, 0.85);
    std::vector<Vec2> dense_poly2d;
    std::vector<Vec3> boundary_xy_h;
    for (std::size_t i = 0; i < poly2d.size(); ++i) {
        const Vec2& a = poly2d[i];
        const Vec2& b = poly2d[(i + 1) % poly2d.size()];
        const double edge_len = std::hypot(b.x - a.x, b.y - a.y);
        const int segs = std::max(1, static_cast<int>(std::ceil(edge_len / max_edge_len)));
        for (int s = 0; s < segs; ++s) {
            const double t = static_cast<double>(s) / static_cast<double>(segs);
            const Vec2 p{a.x + t * (b.x - a.x), a.y + t * (b.y - a.y)};
            dense_poly2d.push_back(p);
            boundary_xy_h.push_back(Vec3{p.x, p.y, 0.0});
        }
    }

    return SolveTriangulatedSurface(
        dense_poly2d,
        boundary_xy_h,
        interior_pts,
        base_plane,
        closed.closure_error_m,
        closed.total_perimeter_m,
        options.material_repose_angle_deg);
}

VolumeSolveResult TinDelaunaySolver::SolveTriangulatedSurface(
    const std::vector<Vec2>& closed_ccw_polygon,
    const std::vector<Vec3>& boundary_xy_height,
    const std::vector<Vec3>& interior_xy_height,
    const BasePlane& base_plane,
    double closure_drift_m,
    double perimeter_m,
    double repose_angle_deg) {
    VolumeSolveResult res;
    res.heatmap_height_m.fill(-1.0f);
    res.cross_section_m.fill(0.0f);

    if (closed_ccw_polygon.size() < 3 || boundary_xy_height.size() != closed_ccw_polygon.size()) {
        return res;
    }

    const int n_boundary = static_cast<int>(boundary_xy_height.size());
    std::vector<Vec3> all_verts;
    std::vector<Vec2> all_xy;
    all_verts.reserve(boundary_xy_height.size() + interior_xy_height.size());
    all_xy.reserve(boundary_xy_height.size() + interior_xy_height.size());

    for (const auto& bv : boundary_xy_height) {
        all_verts.push_back(Vec3{bv.x, bv.y, std::max(0.0, bv.z)});
        all_xy.push_back(Vec2{bv.x, bv.y});
    }
    for (const auto& iv : interior_xy_height) {
        // Avoid exact duplicate XY coordinates with existing vertices
        bool dup = false;
        for (const auto& existing : all_xy) {
            const double dx = iv.x - existing.x;
            const double dy = iv.y - existing.y;
            if (dx * dx + dy * dy < 1e-4) {
                dup = true;
                break;
            }
        }
        if (!dup) {
            all_verts.push_back(Vec3{iv.x, iv.y, std::max(0.0, iv.z)});
            all_xy.push_back(Vec2{iv.x, iv.y});
        }
    }

    std::vector<std::pair<int, int>> constraints;
    constraints.reserve(static_cast<std::size_t>(n_boundary));
    for (int i = 0; i < n_boundary; ++i) {
        constraints.emplace_back(i, (i + 1) % n_boundary);
    }

    const auto raw_tris = BuildConstrainedDelaunay2D(all_xy, constraints);

    // Filter triangles strictly inside the (possibly concave) base polygon & integrate exact prisms!
    double total_vol = 0.0;
    double total_area = 0.0;
    double max_h = 0.0;

    res.mesh_triangles.reserve(raw_tris.size());
    for (const auto& t : raw_tris) {
        const Vec3& v0 = all_verts[static_cast<std::size_t>(t.i0)];
        const Vec3& v1 = all_verts[static_cast<std::size_t>(t.i1)];
        const Vec3& v2 = all_verts[static_cast<std::size_t>(t.i2)];
        const Vec2 centroid{(v0.x + v1.x + v2.x) / 3.0, (v0.y + v1.y + v2.y) / 3.0};
        if (!BowditchClosure::PointInPolygon2D(centroid, closed_ccw_polygon)) {
            continue;
        }
        const double area2d = 0.5 * std::fabs(
            (v1.x - v0.x) * (v2.y - v0.y) - (v2.x - v0.x) * (v1.y - v0.y));
        if (area2d < 1e-9) {
            continue;
        }
        const double mean_tri_h = (v0.z + v1.z + v2.z) / 3.0;
        total_vol += area2d * mean_tri_h;
        total_area += area2d;
        max_h = std::max(max_h, std::max(v0.z, std::max(v1.z, v2.z)));
        res.mesh_triangles.push_back(t);
    }

    if (total_area < 1e-5 || res.mesh_triangles.empty()) {
        return res;
    }

    // Bounding box
    double min_x = closed_ccw_polygon[0].x, max_x = closed_ccw_polygon[0].x;
    double min_y = closed_ccw_polygon[0].y, max_y = closed_ccw_polygon[0].y;
    for (const auto& p : closed_ccw_polygon) {
        min_x = std::min(min_x, p.x);
        max_x = std::max(max_x, p.x);
        min_y = std::min(min_y, p.y);
        max_y = std::max(max_y, p.y);
    }
    const double span_x = std::max(0.05, max_x - min_x);
    const double span_y = std::max(0.05, max_y - min_y);

    // Rasterize exact TIN into 64x64 heatmap + compute spatial coverage & slope-capped upper bound
    const double tan_repose = std::tan(std::clamp(repose_angle_deg, 18.0, 55.0) * (kPi / 180.0));
    const double cov_radius = std::clamp(std::hypot(span_x, span_y) * 0.16, 0.35, 1.35);
    const double cov_radius2 = cov_radius * cov_radius;

    int inside_cells = 0;
    int covered_cells = 0;
    double slope_cap_extra_vol = 0.0;
    const double cell_area = (span_x / VolumeSolveResult::kHeatmapDim) *
                             (span_y / VolumeSolveResult::kHeatmapDim);

    struct TriAabb {
        double x0;
        double x1;
        double y0;
        double y1;
    };
    std::vector<TriAabb> tri_aabbs;
    tri_aabbs.reserve(res.mesh_triangles.size());
    for (const auto& t : res.mesh_triangles) {
        const Vec3& v0 = all_verts[static_cast<std::size_t>(t.i0)];
        const Vec3& v1 = all_verts[static_cast<std::size_t>(t.i1)];
        const Vec3& v2 = all_verts[static_cast<std::size_t>(t.i2)];
        tri_aabbs.push_back(TriAabb{
            std::min({v0.x, v1.x, v2.x}) - 1e-5,
            std::max({v0.x, v1.x, v2.x}) + 1e-5,
            std::min({v0.y, v1.y, v2.y}) - 1e-5,
            std::max({v0.y, v1.y, v2.y}) + 1e-5,
        });
    }

    for (int gy = 0; gy < VolumeSolveResult::kHeatmapDim; ++gy) {
        const double py = min_y + ((static_cast<double>(gy) + 0.5) / VolumeSolveResult::kHeatmapDim) * span_y;
        for (int gx = 0; gx < VolumeSolveResult::kHeatmapDim; ++gx) {
            const double px = min_x + ((static_cast<double>(gx) + 0.5) / VolumeSolveResult::kHeatmapDim) * span_x;
            const Vec2 p{px, py};
            if (!BowditchClosure::PointInPolygon2D(p, closed_ccw_polygon)) {
                continue;
            }
            ++inside_cells;

            // Find triangle containing p for exact barycentric height (AABB pre-filtered)
            double h_val = 0.0;
            for (std::size_t ti = 0; ti < res.mesh_triangles.size(); ++ti) {
                const auto& box = tri_aabbs[ti];
                if (px < box.x0 || px > box.x1 || py < box.y0 || py > box.y1) {
                    continue;
                }
                const auto& t = res.mesh_triangles[ti];
                if (BarycentricHeight(
                        p,
                        all_verts[static_cast<std::size_t>(t.i0)],
                        all_verts[static_cast<std::size_t>(t.i1)],
                        all_verts[static_cast<std::size_t>(t.i2)],
                        h_val)) {
                    break;
                }
            }
            h_val = std::max(0.0, h_val);
            res.heatmap_height_m[static_cast<std::size_t>(gy * VolumeSolveResult::kHeatmapDim + gx)] =
                static_cast<float>(h_val);

            // Check if any real interior observation is within cov_radius
            bool has_nearby_sample = false;
            for (const auto& iv : interior_xy_height) {
                const double dx = px - iv.x;
                const double dy = py - iv.y;
                if (dx * dx + dy * dy <= cov_radius2) {
                    has_nearby_sample = true;
                    break;
                }
            }
            if (has_nearby_sample) {
                ++covered_cells;
            } else {
                // Estimate potential unobserved material capped by natural angle of repose
                const double d_bound = DistToPolygonBoundary2D(p, closed_ccw_polygon);
                const double cap_h = d_bound * tan_repose;
                if (cap_h > h_val) {
                    slope_cap_extra_vol += (cap_h - h_val) * cell_area * 0.35;
                }
            }
        }
    }

    // Extract central cross-section along longer axis
    const bool slice_along_x = (span_x >= span_y);
    const int mid_idx = VolumeSolveResult::kHeatmapDim / 2;
    for (int k = 0; k < VolumeSolveResult::kProfileSamples; ++k) {
        const int idx = slice_along_x
                            ? (mid_idx * VolumeSolveResult::kHeatmapDim + k)
                            : (k * VolumeSolveResult::kHeatmapDim + mid_idx);
        res.cross_section_m[static_cast<std::size_t>(k)] =
            std::max(0.0f, res.heatmap_height_m[static_cast<std::size_t>(idx)]);
    }

    const double coverage = (inside_cells > 0)
                                ? (100.0 * static_cast<double>(covered_cells) / static_cast<double>(inside_cells))
                                : 0.0;

    // Honest uncertainty model combining loop closure drift, base plane RMS, and surface coverage
    const double drift_ratio = (perimeter_m > 0.5) ? (closure_drift_m / perimeter_m) : 0.0;
    const double base_rms_ratio = (max_h > 0.2) ? (base_plane.rms_residual_m / max_h) : 0.03;
    const double cov_penalty = (1.0 - std::clamp(coverage / 100.0, 0.0, 1.0)) * 0.10;
    const double unc_frac = std::clamp(0.022 + 1.5 * drift_ratio + 0.5 * base_rms_ratio + cov_penalty, 0.02, 0.22);

    res.valid = true;
    res.volume_m3 = total_vol;
    res.volume_min_m3 = std::max(0.0, total_vol * (1.0 - unc_frac));
    res.volume_max_m3 = total_vol * (1.0 + unc_frac) + slope_cap_extra_vol * 0.30;
    res.uncertainty_pct = unc_frac * 100.0;
    res.base_area_m2 = total_area;
    res.perimeter_m = perimeter_m;
    res.max_height_m = max_h;
    res.mean_height_m = total_vol / total_area;
    res.coverage_pct = coverage;
    res.closure_drift_m = closure_drift_m;
    res.base_slope_deg = base_plane.slope_deg;
    res.triangle_count = static_cast<int>(res.mesh_triangles.size());
    res.filtered_point_count = static_cast<int>(interior_xy_height.size());
    res.base_plane = base_plane;
    res.min_x = min_x;
    res.max_x = max_x;
    res.min_y = min_y;
    res.max_y = max_y;
    res.mesh_vertices = std::move(all_verts);
    res.closed_perimeter_xy = closed_ccw_polygon;

    return res;
}

}  // namespace acopio::geom
