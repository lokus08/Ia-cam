#include <jni.h>

#include <algorithm>
#include <cstring>
#include <vector>

#include "geometry/bunker_cell_solver.h"
#include "geometry/geometric_and_classifier.h"
#include "geometry/plane_fitter.h"
#include "geometry/tin_delaunay_solver.h"

namespace {

/**
 * Packs a VolumeSolveResult into a flat FloatArray returned to Kotlin:
 * [0..19]   Header (20 floats):
 *   0: valid (1/0)
 *   1: volume_m3
 *   2: volume_min_m3
 *   3: volume_max_m3
 *   4: uncertainty_pct
 *   5: base_area_m2
 *   6: perimeter_m
 *   7: max_height_m
 *   8: mean_height_m
 *   9: coverage_pct
 *  10: closure_drift_m
 *  11: base_slope_deg
 *  12: triangle_count
 *  13: filtered_point_count
 *  14: min_x
 *  15: max_x
 *  16: min_y
 *  17: max_y
 *  18: mesh_vertex_count
 *  19: mesh_tri_count
 * [20..4115]  heatmap_height_m (64 * 64 = 4096 floats)
 * [4116..4179] cross_section_m (64 floats)
 * [4180 .. 4180 + 3*V - 1]  mesh_vertices (x, y, h)
 * [4180 + 3*V .. 4180 + 3*V + 3*T - 1] mesh_triangles (i0, i1, i2 as float)
 */
jfloatArray PackVolumeResult(JNIEnv* env, const acopio::geom::VolumeSolveResult& r) {
    const int v_cnt = std::min<int>(static_cast<int>(r.mesh_vertices.size()), 650);
    const int t_cnt = std::min<int>(static_cast<int>(r.mesh_triangles.size()), 1200);
    const int header_and_maps = 20 + 4096 + 64;
    const int total_len = header_and_maps + v_cnt * 3 + t_cnt * 3;

    std::vector<float> buf(static_cast<std::size_t>(total_len), 0.0f);
    buf[0] = r.valid ? 1.0f : 0.0f;
    buf[1] = static_cast<float>(r.volume_m3);
    buf[2] = static_cast<float>(r.volume_min_m3);
    buf[3] = static_cast<float>(r.volume_max_m3);
    buf[4] = static_cast<float>(r.uncertainty_pct);
    buf[5] = static_cast<float>(r.base_area_m2);
    buf[6] = static_cast<float>(r.perimeter_m);
    buf[7] = static_cast<float>(r.max_height_m);
    buf[8] = static_cast<float>(r.mean_height_m);
    buf[9] = static_cast<float>(r.coverage_pct);
    buf[10] = static_cast<float>(r.closure_drift_m);
    buf[11] = static_cast<float>(r.base_slope_deg);
    buf[12] = static_cast<float>(r.triangle_count);
    buf[13] = static_cast<float>(r.filtered_point_count);
    buf[14] = static_cast<float>(r.min_x);
    buf[15] = static_cast<float>(r.max_x);
    buf[16] = static_cast<float>(r.min_y);
    buf[17] = static_cast<float>(r.max_y);
    buf[18] = static_cast<float>(v_cnt);
    buf[19] = static_cast<float>(t_cnt);

    std::memcpy(buf.data() + 20, r.heatmap_height_m.data(), 4096 * sizeof(float));
    std::memcpy(buf.data() + 20 + 4096, r.cross_section_m.data(), 64 * sizeof(float));

    int off = header_and_maps;
    for (int i = 0; i < v_cnt; ++i) {
        buf[static_cast<std::size_t>(off++)] = static_cast<float>(r.mesh_vertices[static_cast<std::size_t>(i)].x);
        buf[static_cast<std::size_t>(off++)] = static_cast<float>(r.mesh_vertices[static_cast<std::size_t>(i)].y);
        buf[static_cast<std::size_t>(off++)] = static_cast<float>(r.mesh_vertices[static_cast<std::size_t>(i)].z);
    }
    for (int i = 0; i < t_cnt; ++i) {
        const auto& tri = r.mesh_triangles[static_cast<std::size_t>(i)];
        if (tri.i0 < v_cnt && tri.i1 < v_cnt && tri.i2 < v_cnt) {
            buf[static_cast<std::size_t>(off++)] = static_cast<float>(tri.i0);
            buf[static_cast<std::size_t>(off++)] = static_cast<float>(tri.i1);
            buf[static_cast<std::size_t>(off++)] = static_cast<float>(tri.i2);
        } else {
            buf[static_cast<std::size_t>(off++)] = 0.0f;
            buf[static_cast<std::size_t>(off++)] = 0.0f;
            buf[static_cast<std::size_t>(off++)] = 0.0f;
        }
    }

    jfloatArray arr = env->NewFloatArray(total_len);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, total_len, buf.data());
    }
    return arr;
}

}  // namespace

extern "C" {

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeSolveFreeStockpileTin(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray perimeter_xyz,
    jfloatArray surface_xyzw,
    jboolean last_is_closing_shot,
    jfloat metric_scale_factor,
    jfloat repose_angle_deg,
    jfloat manual_peak_height_m) {
    std::vector<acopio::geom::Vec3> perim;
    if (perimeter_xyz != nullptr) {
        const jsize len = env->GetArrayLength(perimeter_xyz);
        std::vector<float> tmp(static_cast<std::size_t>(len));
        env->GetFloatArrayRegion(perimeter_xyz, 0, len, tmp.data());
        for (jsize i = 0; i + 2 < len; i += 3) {
            perim.push_back(acopio::geom::Vec3{tmp[static_cast<std::size_t>(i)],
                                               tmp[static_cast<std::size_t>(i + 1)],
                                               tmp[static_cast<std::size_t>(i + 2)]});
        }
    }

    std::vector<acopio::geom::WeightedPoint3D> surf;
    if (surface_xyzw != nullptr) {
        const jsize len = env->GetArrayLength(surface_xyzw);
        std::vector<float> tmp(static_cast<std::size_t>(len));
        env->GetFloatArrayRegion(surface_xyzw, 0, len, tmp.data());
        for (jsize i = 0; i + 3 < len; i += 4) {
            surf.push_back(acopio::geom::WeightedPoint3D{tmp[static_cast<std::size_t>(i)],
                                                         tmp[static_cast<std::size_t>(i + 1)],
                                                         tmp[static_cast<std::size_t>(i + 2)],
                                                         tmp[static_cast<std::size_t>(i + 3)]});
        }
    }

    acopio::geom::TinSolveOptions opts;
    opts.last_perimeter_point_is_closing_shot = (last_is_closing_shot == JNI_TRUE);
    opts.metric_scale_factor = static_cast<double>(metric_scale_factor);
    opts.material_repose_angle_deg = static_cast<double>(repose_angle_deg);
    opts.manual_peak_height_m = static_cast<double>(manual_peak_height_m);

    const auto res = acopio::geom::TinDelaunaySolver::SolveFreeStockpile(perim, surf, opts);
    return PackVolumeResult(env, res);
}

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeSolveBunkerRapid(
    JNIEnv* env,
    jobject /*thiz*/,
    jint wall_count,
    jfloat width_m,
    jfloat depth_m,
    jfloat wall_height_m,
    jfloat repose_deg,
    jfloatArray profile9) {
    acopio::geom::BunkerDefinition def{
        .wall_count = wall_count,
        .width_m = width_m,
        .depth_m = depth_m,
        .wall_height_m = wall_height_m,
        .repose_angle_deg = repose_deg,
    };
    acopio::geom::BunkerRapidProfile prof{};
    if (profile9 != nullptr && env->GetArrayLength(profile9) >= 9) {
        float p[9]{};
        env->GetFloatArrayRegion(profile9, 0, 9, p);
        prof.back_left_h_m = p[0];
        prof.back_center_h_m = p[1];
        prof.back_right_h_m = p[2];
        prof.mid_left_h_m = p[3];
        prof.mid_center_h_m = p[4];
        prof.mid_right_h_m = p[5];
        prof.toe_from_back_left_m = p[6];
        prof.toe_from_back_center_m = p[7];
        prof.toe_from_back_right_m = p[8];
    }

    const auto res = acopio::geom::BunkerCellSolver::SolveFromRapidProfile(def, prof);
    return PackVolumeResult(env, res);
}

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeSolveBunkerPointCloud(
    JNIEnv* env,
    jobject /*thiz*/,
    jint wall_count,
    jfloat width_m,
    jfloat depth_m,
    jfloat wall_height_m,
    jfloat repose_deg,
    jfloatArray local_xyzw) {
    acopio::geom::BunkerDefinition def{
        .wall_count = wall_count,
        .width_m = width_m,
        .depth_m = depth_m,
        .wall_height_m = wall_height_m,
        .repose_angle_deg = repose_deg,
    };

    std::vector<acopio::geom::WeightedPoint3D> pts;
    if (local_xyzw != nullptr) {
        const jsize len = env->GetArrayLength(local_xyzw);
        std::vector<float> tmp(static_cast<std::size_t>(len));
        env->GetFloatArrayRegion(local_xyzw, 0, len, tmp.data());
        for (jsize i = 0; i + 3 < len; i += 4) {
            pts.push_back(acopio::geom::WeightedPoint3D{tmp[static_cast<std::size_t>(i)],
                                                        tmp[static_cast<std::size_t>(i + 1)],
                                                        tmp[static_cast<std::size_t>(i + 2)],
                                                        tmp[static_cast<std::size_t>(i + 3)]});
        }
    }

    const auto res = acopio::geom::BunkerCellSolver::SolveFromLocalPointCloud(def, pts);
    return PackVolumeResult(env, res);
}

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeAlignMonocularDepthRansac(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray rel_depth,
    jfloatArray metric_depth_m) {
    std::vector<double> rel;
    std::vector<double> met;
    if (rel_depth != nullptr && metric_depth_m != nullptr) {
        const jsize n = std::min(env->GetArrayLength(rel_depth), env->GetArrayLength(metric_depth_m));
        std::vector<float> r_f(static_cast<std::size_t>(n));
        std::vector<float> m_f(static_cast<std::size_t>(n));
        env->GetFloatArrayRegion(rel_depth, 0, n, r_f.data());
        env->GetFloatArrayRegion(metric_depth_m, 0, n, m_f.data());
        rel.assign(r_f.begin(), r_f.end());
        met.assign(m_f.begin(), m_f.end());
    }
    const auto fit = acopio::geom::PlaneFitter::AlignMonocularDepthRansac(rel, met);
    float out[5] = {
        fit.valid ? 1.0f : 0.0f,
        static_cast<float>(fit.scale_a),
        static_cast<float>(fit.shift_b),
        static_cast<float>(fit.inlier_count),
        static_cast<float>(fit.rmse_m),
    };
    jfloatArray arr = env->NewFloatArray(5);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, 5, out);
    }
    return arr;
}

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeClassifyScene(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray features14) {
    acopio::geom::SceneClassifierInput in{};
    if (features14 != nullptr && env->GetArrayLength(features14) >= 14) {
        const jsize len = env->GetArrayLength(features14);
        float f[15]{};
        env->GetFloatArrayRegion(features14, 0, std::min<jsize>(len, 15), f);
        in.wall_left_ratio = f[0];
        in.wall_center_ratio = f[1];
        in.wall_right_ratio = f[2];
        in.ceiling_ratio = f[3];
        in.sky_ratio = f[4];
        in.ground_pile_ratio = f[5];
        in.ar_vertical_planes = static_cast<int>(f[6]);
        in.ar_orthogonal_walls = f[7] > 0.5f;
        in.ar_tracking_stable = f[8] > 0.5f;
        in.estimated_width_m = f[9];
        in.estimated_length_m = f[10];
        in.estimated_height_m = f[11];
        in.mean_distance_m = f[12];
        in.concavity_ratio = f[13];
        in.multi_crest_count = (len >= 15) ? std::max(1, static_cast<int>(f[14])) : 1;
    }
    const auto c = acopio::geom::GeometricAndClassifier::ClassifyScene(in);
    float out[5] = {
        static_cast<float>(static_cast<int>(c.stockpile_type)),
        static_cast<float>(static_cast<int>(c.recommended_tool)),
        static_cast<float>(c.detected_walls),
        c.confidence,
        c.is_indoor_shed ? 1.0f : 0.0f,
    };
    jfloatArray arr = env->NewFloatArray(5);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, 5, out);
    }
    return arr;
}

JNIEXPORT jfloatArray JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeSolveGeometricShape(
    JNIEnv* env,
    jobject /*thiz*/,
    jint shape_id,
    jfloat p1,
    jfloat p2,
    jfloat p3,
    jfloat p4,
    jfloat p5) {
    const auto r = acopio::geom::GeometricAndClassifier::SolveShape(
        static_cast<acopio::geom::GeometricShape>(shape_id), p1, p2, p3, p4, p5);
    float out[3] = {
        static_cast<float>(r.volume_m3),
        static_cast<float>(r.base_area_m2),
        static_cast<float>(r.slope_angle_deg),
    };
    jfloatArray arr = env->NewFloatArray(3);
    if (arr != nullptr) {
        env->SetFloatArrayRegion(arr, 0, 3, out);
    }
    return arr;
}

JNIEXPORT jfloat JNICALL
Java_com_acopioscan_app_bridge_NativeGeometryBridge_nativeComputeInclinometerHeight(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jfloat horizontal_dist_m,
    jfloat alpha_base_deg,
    jfloat alpha_peak_deg) {
    return static_cast<jfloat>(
        acopio::geom::GeometricAndClassifier::ComputeInclinometerHeight(
            horizontal_dist_m, alpha_base_deg, alpha_peak_deg));
}

}  // extern "C"
