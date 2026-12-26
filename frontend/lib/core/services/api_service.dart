import 'package:dio/dio.dart';
import 'dart:typed_data';
import '../constants/app_config.dart';
import 'notification_log_service.dart';
import 'storage_service.dart';

class ApiService {
  ApiService._();
  static final ApiService instance = ApiService._();

  late final Dio _dio;
  bool _initialized = false;

  /// Called with the server's message when the stored sign-in is no longer
  /// valid. It has already been removed from the phone.
  void Function(String message)? onSessionEnded;

  // ─── Initialize once on app start ─────────────────
  Future<void> init() async {
    if (_initialized) return;

    _dio = Dio(BaseOptions(
      baseUrl: AppConfig.backendUrl,
      connectTimeout: const Duration(seconds: 15),
      receiveTimeout: const Duration(seconds: 15),
      headers: {
        'Content-Type': 'application/json',
        'Accept': 'application/json',
      },
    ));

    // ─── Add auth token to every request ──────────
    _dio.interceptors.add(
      InterceptorsWrapper(
        onRequest: (options, handler) async {
          final token = await StorageService.instance.getToken();
          if (token != null) {
            options.headers['Authorization'] = 'Bearer $token';
          }
          handler.next(options);
        },
        onError: (error, handler) async {
          // 401 = token expired → clear session
          try {
            if (error.response?.statusCode == 401 &&
                await _isCurrentSession(error.requestOptions)) {
              await StorageService.instance.clearAll();
              // Same as an explicit logout: the notification log belongs to
              // the session that just ended, so the next account signed in
              // on this device must not inherit it.
              await NotificationLogService.instance.clear();
              onSessionEnded?.call(getErrorMessage(error));
            }
          } catch (_) {
            // The caller still gets its answer when the phone's storage fails.
          }
          handler.next(error);
        },
      ),
    );

    _initialized = true;
  }

  // A late answer to the previous sign-in says nothing about this one.
  Future<bool> _isCurrentSession(RequestOptions request) async {
    final token = await StorageService.instance.getToken();
    return request.headers['Authorization'] ==
        (token == null ? null : 'Bearer $token');
  }

  // ─── GET ──────────────────────────────────────────
  Future<Response> get(
    String path, {
    Map<String, dynamic>? queryParams,
  }) async {
    await init();
    return _dio.get(path, queryParameters: queryParams);
  }

  // ─── POST ─────────────────────────────────────────
  Future<Response> post(
    String path, {
    dynamic data,
  }) async {
    await init();
    return _dio.post(path, data: data);
  }

  // ─── PUT ──────────────────────────────────────────
  Future<Response> put(
    String path, {
    dynamic data,
  }) async {
    await init();
    return _dio.put(path, data: data);
  }

  // ─── PATCH ────────────────────────────────────────
  Future<Response> patch(
    String path, {
    dynamic data,
  }) async {
    await init();
    return _dio.patch(path, data: data);
  }

  // ─── DELETE ───────────────────────────────────────
  Future<Response> delete(String path) async {
    await init();
    return _dio.delete(path);
  }

  // ─── GET raw bytes (authenticated image fetch) ────
  // NEW — needed for driver documents and other private
  // images. Image.network() can't attach the JWT auth
  // header, so the admin/driver document viewers fetch
  // bytes through Dio (which already has the interceptor)
  // and render them with Image.memory() instead.
  Future<Uint8List> getBytes(String path) async {
    await init();
    final response = await _dio.get<List<int>>(
      path,
      options: Options(responseType: ResponseType.bytes),
    );
    return Uint8List.fromList(response.data ?? []);
  }

  // ─── Upload image (multipart — web + mobile) ──────
  Future<Response> uploadImageBytes(
    String path,
    Uint8List bytes,
    String filename,
    String fieldName,
  ) async {
    await init();
    final formData = FormData.fromMap({
      fieldName: MultipartFile.fromBytes(
        bytes,
        filename: filename,
      ),
    });
    return _dio.post(
      path,
      data: formData,
      options: Options(
        headers: {'Content-Type': 'multipart/form-data'},
      ),
    );
  }

  /// What the server says about a request it understood but refuses, for
  /// example an address that is too far away. Trying again will not help.
  static String? refusal(Object error) =>
      error is DioException && error.response?.statusCode == 422
          ? getErrorMessage(error)
          : null;

  // ─── Error message helper ─────────────────────────
  static String getErrorMessage(dynamic error) {
    if (error is DioException) {
      final data = error.response?.data;
      if (data is Map && data['message'] != null) {
        return data['message'].toString();
      }
      switch (error.type) {
        case DioExceptionType.connectionTimeout:
          return 'Connection timeout. Check your internet.';
        case DioExceptionType.receiveTimeout:
          return 'Server is taking too long to respond.';
        case DioExceptionType.connectionError:
          return 'Cannot reach Faster. Check your internet connection and '
              'try again.';
        default:
          return 'Something went wrong. Please try again.';
      }
    }
    return error.toString();
  }
}
