#include "geometry/bowditch_closure.h"

#include <algorithm>
#include <cmath>

namespace acopio::geom {

BowditchResult BowditchClosure::AdjustLoop(
    const std::vector<Vec3>& raw_walk,
    bool last_point_is_closing_shot) {
    BowditchResult res;
    if (raw_walk.size() < 3) {
        res.adjusted_vertices = raw_walk;
        return res;
    }

    const std::size_t n_pts = raw_walk.size();
    std::vector<double> cum_dist(n_pts, 0.0);
    for (std::size_t i = 1; i < n_pts; ++i) {
        const double dx = raw_walk[i].x - raw_walk[i - 1].x;
        const double dy = raw_walk[i].y - raw_walk[i - 1].y;
        const double dz = raw_walk[i].z - raw_walk[i - 1].z;
        cum_dist[i] = cum_dist[i - 1] + std::sqrt(dx * dx + dy * dy + dz * dz);
    }

    const double total_len = cum_dist.back();
    res.total_perimeter_m = total_len;

    if (!last_point_is_closing_shot || n_pts < 4 || total_len < 1e-6) {
        // Compute closed polygon perimeter including edge from last back to first
        const double dx = raw_walk.front().x - raw_walk.back().x;
        const double dy = raw_walk.front().y - raw_walk.back().y;
        res.total_perimeter_m = total_len + std::hypot(dx, dy);
        res.adjusted_vertices = raw_walk;
        res.closure_error_m = 0.0;
        return res;
    }

    // Closure error vector: difference between start P0 and re-observed closing point P_last
    const double ex = raw_walk.front().x - raw_walk.back().x;
    const double ey = raw_walk.front().y - raw_walk.back().y;
    const double ez = raw_walk.front().z - raw_walk.back().z;
    res.closure_error_m = std::sqrt(ex * ex + ey * ey + ez * ez);

    // Redistribute drift proportionally to cumulative walked distance (Compass / Bowditch rule)
    res.adjusted_vertices.reserve(n_pts - 1);
    for (std::size_t i = 0; i < n_pts - 1; ++i) {
        const double frac = cum_dist[i] / total_len;
        res.adjusted_vertices.push_back(Vec3{
            .x = raw_walk[i].x + frac * ex,
            .y = raw_walk[i].y + frac * ey,
            .z = raw_walk[i].z + frac * ez,
        });
    }

    // Recompute exact closed horizontal perimeter
    double perim = 0.0;
    const std::size_t m = res.adjusted_vertices.size();
    for (std::size_t i = 0; i < m; ++i) {
        const auto& a = res.adjusted_vertices[i];
        const auto& b = res.adjusted_vertices[(i + 1) % m];
        perim += std::hypot(b.x - a.x, b.y - a.y);
    }
    res.total_perimeter_m = perim;
    return res;
}

void BowditchClosure::ApplyMetricScale(
    std::vector<Vec3>& points,
    double scale_factor,
    const Vec3& pivot) {
    if (std::fabs(scale_factor - 1.0) < 1e-7 || scale_factor <= 0.1 || scale_factor > 10.0) {
        return;
    }
    for (auto& p : points) {
        p.x = pivot.x + (p.x - pivot.x) * scale_factor;
        p.y = pivot.y + (p.y - pivot.y) * scale_factor;
        p.z = pivot.z + (p.z - pivot.z) * scale_factor;
    }
}

void BowditchClosure::ApplyMetricScale(
    std::vector<WeightedPoint3D>& points,
    double scale_factor,
    const Vec3& pivot) {
    if (std::fabs(scale_factor - 1.0) < 1e-7 || scale_factor <= 0.1 || scale_factor > 10.0) {
        return;
    }
    for (auto& p : points) {
        p.x = pivot.x + (p.x - pivot.x) * scale_factor;
        p.y = pivot.y + (p.y - pivot.y) * scale_factor;
        p.z = pivot.z + (p.z - pivot.z) * scale_factor;
    }
}

double BowditchClosure::SignedPolygonArea2D(const std::vector<Vec2>& poly) noexcept {
    const std::size_t n = poly.size();
    if (n < 3) {
        return 0.0;
    }
    double sum = 0.0;
    for (std::size_t i = 0; i < n; ++i) {
        const auto& a = poly[i];
        const auto& b = poly[(i + 1) % n];
        sum += a.x * b.y - b.x * a.y;
    }
    return 0.5 * sum;
}

namespace {

double Cross2(const Vec3& a, const Vec3& b, const Vec3& c) noexcept {
    return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
}

bool ProperIntersect2D(const Vec3& a, const Vec3& b, const Vec3& c, const Vec3& d) noexcept {
    const double c1 = Cross2(a, b, c);
    const double c2 = Cross2(a, b, d);
    const double c3 = Cross2(c, d, a);
    const double c4 = Cross2(c, d, b);
    constexpr double kEps = 1e-9;
    return ((c1 > kEps && c2 < -kEps) || (c1 < -kEps && c2 > kEps)) &&
           ((c3 > kEps && c4 < -kEps) || (c3 < -kEps && c4 > kEps));
}

}  // namespace

bool BowditchClosure::UntangleSelfIntersections2Opt(std::vector<Vec3>& poly) {
    const std::size_t n = poly.size();
    if (n < 4) {
        return false;
    }
    bool any_untangled = false;
    for (int pass = 0; pass < 16; ++pass) {
        bool swapped = false;
        for (std::size_t i = 0; i < n && !swapped; ++i) {
            const std::size_t i_next = (i + 1) % n;
            for (std::size_t j = i + 2; j < n; ++j) {
                const std::size_t j_next = (j + 1) % n;
                if (i == j_next) {
                    continue;  // Adjacent edges share a vertex
                }
                if (ProperIntersect2D(poly[i], poly[i_next], poly[j], poly[j_next])) {
                    std::reverse(
                        poly.begin() + static_cast<std::ptrdiff_t>(i + 1),
                        poly.begin() + static_cast<std::ptrdiff_t>(j + 1));
                    swapped = true;
                    any_untangled = true;
                    break;
                }
            }
        }
        if (!swapped) {
            break;
        }
    }
    return any_untangled;
}

void BowditchClosure::EnsureCounterClockwise(std::vector<Vec2>& poly) {
    if (SignedPolygonArea2D(poly) < 0.0) {
        std::reverse(poly.begin(), poly.end());
    }
}

void BowditchClosure::EnsureCounterClockwise(std::vector<Vec3>& poly) {
    std::vector<Vec2> xy;
    xy.reserve(poly.size());
    for (const auto& p : poly) {
        xy.push_back(Vec2{p.x, p.y});
    }
    if (SignedPolygonArea2D(xy) < 0.0) {
        std::reverse(poly.begin(), poly.end());
    }
}

bool BowditchClosure::PointInPolygon2D(const Vec2& p, const std::vector<Vec2>& poly) noexcept {
    const std::size_t n = poly.size();
    if (n < 3) {
        return false;
    }
    bool inside = false;
    for (std::size_t i = 0, j = n - 1; i < n; j = i++) {
        const double xi = poly[i].x;
        const double yi = poly[i].y;
        const double xj = poly[j].x;
        const double yj = poly[j].y;

        // Note: (yi > p.y) != (yj > p.y) strictly guarantees yj != yi
        const bool intersect = ((yi > p.y) != (yj > p.y)) &&
                               (p.x < (xj - xi) * (p.y - yi) / (yj - yi) + xi);
        if (intersect) {
            inside = !inside;
        }
    }
    return inside;
}

}  // namespace acopio::geom
