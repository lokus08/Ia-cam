#include "geometry/plane_fitter.h"

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace acopio::geom {

namespace {

bool Solve3x3Symmetric(
    double m00, double m01, double m02,
    double m11, double m12, double m22,
    double rhs0, double rhs1, double rhs2,
    double& x0, double& x1, double& x2) noexcept {
    // Direct Cramer / cofactors for 3x3 symmetric normal matrix
    const double c00 = m11 * m22 - m12 * m12;
    const double c01 = -(m01 * m22 - m12 * m02);
    const double c02 = m01 * m12 - m11 * m02;

    const double det = m00 * c00 + m01 * c01 + m02 * c02;
    if (std::fabs(det) < 1e-12) {
        return false;
    }

    const double c11 = m00 * m22 - m02 * m02;
    const double c12 = -(m00 * m12 - m01 * m02);
    const double c22 = m00 * m11 - m01 * m01;

    const double inv_det = 1.0 / det;
    x0 = (c00 * rhs0 + c01 * rhs1 + c02 * rhs2) * inv_det;
    x1 = (c01 * rhs0 + c11 * rhs1 + c12 * rhs2) * inv_det;
    x2 = (c02 * rhs0 + c12 * rhs1 + c22 * rhs2) * inv_det;
    return true;
}

BasePlane FitOlsPlane(const std::vector<Vec3>& pts) {
    BasePlane plane;
    if (pts.empty()) {
        return plane;
    }
    double mean_x = 0.0, mean_y = 0.0, mean_z = 0.0;
    for (const auto& p : pts) {
        mean_x += p.x;
        mean_y += p.y;
        mean_z += p.z;
    }
    const double inv_n = 1.0 / static_cast<double>(pts.size());
    mean_x *= inv_n;
    mean_y *= inv_n;
    mean_z *= inv_n;

    if (pts.size() < 3) {
        plane.c = mean_z;
        return plane;
    }

    // Center coordinates around centroid for numerical stability on large yard coordinates
    double sxx = 0.0, sxy = 0.0, syy = 0.0;
    double sxz = 0.0, syz = 0.0;
    for (const auto& p : pts) {
        const double dx = p.x - mean_x;
        const double dy = p.y - mean_y;
        const double dz = p.z - mean_z;
        sxx += dx * dx;
        sxy += dx * dy;
        syy += dy * dy;
        sxz += dx * dz;
        syz += dy * dz;
    }

    const double det2 = sxx * syy - sxy * sxy;
    if (std::fabs(det2) > 1e-10) {
        plane.a = (syy * sxz - sxy * syz) / det2;
        plane.b = (sxx * syz - sxy * sxz) / det2;
        plane.c = mean_z - plane.a * mean_x - plane.b * mean_y;
    } else {
        plane.a = 0.0;
        plane.b = 0.0;
        plane.c = mean_z;
    }

    // Clamp physically impossible vertical slopes (> 32 deg is clearly corrupted ground data)
    const double grad = std::hypot(plane.a, plane.b);
    if (grad > 0.62) {
        plane.a = 0.0;
        plane.b = 0.0;
        plane.c = mean_z;
    }

    plane.slope_deg = std::atan(std::hypot(plane.a, plane.b)) * (180.0 / 3.14159265358979323846);

    double sq_err = 0.0;
    for (const auto& p : pts) {
        const double r = p.z - plane.ZAt(p.x, p.y);
        sq_err += r * r;
    }
    plane.rms_residual_m = std::sqrt(sq_err * inv_n);
    return plane;
}

}  // namespace

BasePlane PlaneFitter::FitInclinedBasePlane(const std::vector<Vec3>& ground_points) {
    if (ground_points.size() <= 5) {
        return FitOlsPlane(ground_points);
    }

    // Deterministic RANSAC over triples to reject stray high-pile points mistakenly tapped on perimeter
    const std::size_t n = ground_points.size();
    uint32_t rng = 0x5A17C3E1U;
    auto next_idx = [&]() noexcept -> std::size_t {
        rng = rng * 1664525U + 1013904223U;
        return static_cast<std::size_t>(rng % static_cast<uint32_t>(n));
    };

    const int iterations = std::min<int>(80, static_cast<int>(n * 6));
    constexpr double kInlierTolM = 0.14;
    std::vector<Vec3> best_inliers;

    for (int it = 0; it < iterations; ++it) {
        const std::size_t i0 = next_idx();
        const std::size_t i1 = next_idx();
        const std::size_t i2 = next_idx();
        if (i0 == i1 || i1 == i2 || i0 == i2) {
            continue;
        }
        const auto& p0 = ground_points[i0];
        const auto& p1 = ground_points[i1];
        const auto& p2 = ground_points[i2];

        const double ux = p1.x - p0.x, uy = p1.y - p0.y, uz = p1.z - p0.z;
        const double vx = p2.x - p0.x, vy = p2.y - p0.y, vz = p2.z - p0.z;
        const double nx = uy * vz - uz * vy;
        const double ny = uz * vx - ux * vz;
        const double nz = ux * vy - uy * vx;
        if (std::fabs(nz) < 1e-6) {
            continue;
        }
        const double a = -nx / nz;
        const double b = -ny / nz;
        if (std::hypot(a, b) > 0.62) {
            continue;
        }
        const double c = p0.z - a * p0.x - b * p0.y;

        std::vector<Vec3> inliers;
        inliers.reserve(n);
        for (const auto& p : ground_points) {
            if (std::fabs(p.z - (a * p.x + b * p.y + c)) <= kInlierTolM) {
                inliers.push_back(p);
            }
        }
        if (inliers.size() > best_inliers.size()) {
            best_inliers = std::move(inliers);
        }
    }

    if (best_inliers.size() >= 3) {
        return FitOlsPlane(best_inliers);
    }
    return FitOlsPlane(ground_points);
}

DepthScaleFit PlaneFitter::AlignMonocularDepthRansac(
    const std::vector<double>& rel_depth,
    const std::vector<double>& metric_depth_m,
    double inlier_threshold_m) {
    DepthScaleFit best;
    const std::size_t n = std::min(rel_depth.size(), metric_depth_m.size());
    if (n < 4) {
        return best;
    }

    // Filter valid finite positive metric pairs (0.25 m .. 18.0 m)
    std::vector<double> xs;
    std::vector<double> ys;
    xs.reserve(n);
    ys.reserve(n);
    for (std::size_t i = 0; i < n; ++i) {
        if (std::isfinite(rel_depth[i]) && std::isfinite(metric_depth_m[i]) &&
            metric_depth_m[i] >= 0.25 && metric_depth_m[i] <= 18.0) {
            xs.push_back(rel_depth[i]);
            ys.push_back(1.0 / metric_depth_m[i]);  // inverse depth domain (linear with Depth-Anything-V2!)
        }
    }
    const std::size_t m = xs.size();
    if (m < 4) {
        return best;
    }

    uint32_t rng = 0x2F6E2B1U;
    auto next_idx = [&]() noexcept -> std::size_t {
        rng = rng * 1664525U + 1013904223U;
        return static_cast<std::size_t>(rng % static_cast<uint32_t>(m));
    };

    const int trials = std::min<int>(160, static_cast<int>(m * m));
    std::vector<std::size_t> best_inliers;

    for (int t = 0; t < trials; ++t) {
        const std::size_t i0 = next_idx();
        const std::size_t i1 = next_idx();
        if (i0 == i1) {
            continue;
        }
        const double dx = xs[i1] - xs[i0];
        if (std::fabs(dx) < 1e-6) {
            continue;
        }
        const double a = (ys[i1] - ys[i0]) / dx;
        if (a <= 1e-7) {
            // Depth-Anything-V2 inverse depth is strictly positively correlated with 1/Z
            continue;
        }
        const double b = ys[i0] - a * xs[i0];

        std::vector<std::size_t> inliers;
        inliers.reserve(m);
        for (std::size_t k = 0; k < m; ++k) {
            const double pred_inv = a * xs[k] + b;
            if (pred_inv <= 0.03) {
                continue;
            }
            const double pred_z = 1.0 / pred_inv;
            const double true_z = 1.0 / ys[k];
            // Relative tolerance scales gracefully at larger distances
            const double tol = std::max(inlier_threshold_m, 0.08 * true_z);
            if (std::fabs(pred_z - true_z) <= tol) {
                inliers.push_back(k);
            }
        }
        if (inliers.size() > best_inliers.size()) {
            best_inliers = std::move(inliers);
        }
    }

    if (best_inliers.size() < 4) {
        return best;
    }

    // Refit least-squares linear model on RANSAC inliers
    double sx = 0.0, sy = 0.0, sxx = 0.0, sxy = 0.0;
    for (std::size_t idx : best_inliers) {
        sx += xs[idx];
        sy += ys[idx];
        sxx += xs[idx] * xs[idx];
        sxy += xs[idx] * ys[idx];
    }
    const double cnt = static_cast<double>(best_inliers.size());
    const double denom = cnt * sxx - sx * sx;
    if (std::fabs(denom) < 1e-12) {
        return best;
    }

    const double a = (cnt * sxy - sx * sy) / denom;
    const double b = (sy - a * sx) / cnt;
    if (a <= 1e-7) {
        return best;
    }

    double sq_err = 0.0;
    int valid_err = 0;
    for (std::size_t idx : best_inliers) {
        const double pred_inv = a * xs[idx] + b;
        if (pred_inv > 0.03) {
            const double diff = (1.0 / pred_inv) - (1.0 / ys[idx]);
            sq_err += diff * diff;
            ++valid_err;
        }
    }

    best.valid = (valid_err >= 4);
    best.scale_a = a;
    best.shift_b = b;
    best.inlier_count = valid_err;
    best.rmse_m = (valid_err > 0) ? std::sqrt(sq_err / static_cast<double>(valid_err)) : 0.0;
    (void)Solve3x3Symmetric;  // silence unused helper warning if optimized away
    return best;
}

}  // namespace acopio::geom
