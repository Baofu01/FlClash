import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'models.dart';

class FlwException implements Exception {
  FlwException(this.message, {this.code});

  final String message;
  final Object? code;

  @override
  String toString() => message;
}

/// Talks to OpenWrt `/ubus` and FlClash Wrt `flw.manage`.
///
/// Always uses DIRECT (no system proxy) so LAN router calls stay local
/// even when FlClash itself is the system proxy.
///
/// Prefer [connect]: it tries 内网 first, then 外网.
class FlwClient {
  FlwClient(this.connection, {this.via = FlwEndpointKind.lan});

  FlwConnection connection;
  FlwEndpointKind via;

  String? _sessionId;
  DateTime? _expiresAt;
  Map<String, dynamic>? acls;

  /// Open a session: try LAN then remote; first success wins.
  static Future<FlwClient> connect(FlwConnection settings) async {
    final endpoints = settings.endpoints;
    if (endpoints.isEmpty) {
      throw FlwException('请填写内网或外网路由器地址');
    }
    final errors = <String>[];
    for (final endpoint in endpoints) {
      final client = FlwClient(
        settings.forEndpoint(endpoint),
        via: endpoint.kind,
      );
      try {
        await client.login();
        return client;
      } on FlwException catch (e) {
        errors.add('${endpoint.label}：${e.message}');
      } catch (e) {
        errors.add('${endpoint.label}：$e');
      }
    }
    throw FlwException(errors.join('；'));
  }

  Uri get _ubusUri {
    final scheme = connection.scheme == 'https' ? 'https' : 'http';
    final defaultPort = scheme == 'https' ? 443 : 80;
    final port = connection.port ?? defaultPort;
    return Uri(
      scheme: scheme,
      host: connection.host,
      port: port,
      path: '/ubus',
    );
  }

  Duration get _connectTimeout {
    // Fail over to 外网 faster when both are configured.
    if (via == FlwEndpointKind.lan && connection.remoteHost.trim().isNotEmpty) {
      return const Duration(seconds: 4);
    }
    return const Duration(seconds: 12);
  }

  Future<Map<String, dynamic>> _post(Map<String, dynamic> body) async {
    final client = HttpClient();
    client.connectionTimeout = _connectTimeout;
    client.idleTimeout = _connectTimeout;
    client.findProxy = (_) => 'DIRECT';
    client.badCertificateCallback = (_, __, ___) => true;
    try {
      final req = await client.postUrl(_ubusUri);
      req.headers.set(HttpHeaders.contentTypeHeader, 'application/json');
      req.add(utf8.encode(jsonEncode(body)));
      final res = await req.close().timeout(const Duration(seconds: 20));
      final text = await utf8.decodeStream(res);
      if (res.statusCode < 200 || res.statusCode >= 300) {
        throw FlwException('HTTP ${res.statusCode}');
      }
      final data = jsonDecode(text);
      if (data is! Map<String, dynamic>) {
        throw FlwException('无效的 ubus 响应');
      }
      if (data['error'] != null) {
        final err = data['error'];
        throw FlwException(
          err is Map ? '${err['message'] ?? err}' : '$err',
          code: err is Map ? err['code'] : null,
        );
      }
      final result = data['result'];
      if (result is! List || result.isEmpty) {
        throw FlwException('无效的 ubus 结果');
      }
      final status = result[0];
      if (status != 0) {
        throw FlwException('ubus 状态码 $status', code: status);
      }
      final payload = result.length > 1 ? result[1] : <String, dynamic>{};
      if (payload is Map<String, dynamic>) return payload;
      if (payload is Map) return Map<String, dynamic>.from(payload);
      return <String, dynamic>{};
    } on TimeoutException {
      throw FlwException('连接路由器超时');
    } on SocketException catch (e) {
      throw FlwException('无法连接路由器：${e.message}');
    } finally {
      client.close(force: true);
    }
  }

  Future<Map<String, dynamic>> call(
    String object,
    String method,
    Map<String, dynamic> params, {
    String? sessionId,
  }) {
    return _post({
      'jsonrpc': '2.0',
      'id': DateTime.now().millisecondsSinceEpoch,
      'method': 'call',
      'params': [
        sessionId ?? _sessionId ?? '00000000000000000000000000000000',
        object,
        method,
        params,
      ],
    });
  }

  Future<void> login({bool force = false}) async {
    final now = DateTime.now();
    if (!force &&
        _sessionId != null &&
        _expiresAt != null &&
        now.isBefore(_expiresAt!.subtract(const Duration(seconds: 15)))) {
      return;
    }
    final info = await call(
      'session',
      'login',
      {
        'username': connection.username,
        'password': connection.password,
      },
      sessionId: '00000000000000000000000000000000',
    );
    final sid = info['ubus_rpc_session']?.toString();
    if (sid == null || sid.isEmpty) {
      throw FlwException('登录失败：用户名或密码错误');
    }
    _sessionId = sid;
    final ttl = info['timeout'] is num ? (info['timeout'] as num).toInt() : 300;
    _expiresAt = now.add(Duration(seconds: ttl));
    acls = info['acls'] is Map
        ? Map<String, dynamic>.from(info['acls'] as Map)
        : null;
  }

  Future<T> withSession<T>(Future<T> Function() fn) async {
    await login();
    try {
      return await fn();
    } on FlwException catch (e) {
      if (e.code == 6) {
        await login(force: true);
        return await fn();
      }
      rethrow;
    }
  }

  Future<FlwDetectResult> detect() async {
    await login();
    final ubusAcl = acls?['ubus'];
    final hasFlw = ubusAcl is Map && ubusAcl.containsKey('flw');
    if (!hasFlw) {
      return FlwDetectResult(
        detected: false,
        reason: '路由器上未发现 FlClash Wrt（flw），请确认已安装',
        via: via,
      );
    }
    try {
      final status = await statusOp();
      return FlwDetectResult(
        detected: true,
        online: status.online,
        status: status,
        via: via,
      );
    } on FlwException catch (e) {
      return FlwDetectResult(detected: true, reason: e.message, via: via);
    }
  }

  /// Detect using LAN first, then remote.
  static Future<(FlwClient?, FlwDetectResult)> detectConnection(
    FlwConnection settings,
  ) async {
    try {
      final client = await connect(settings);
      final result = await client.detect();
      return (client, result);
    } on FlwException catch (e) {
      return (null, FlwDetectResult(detected: false, reason: e.message));
    }
  }

  Future<Map<String, dynamic>> manage(
    String op, [
    Map<String, dynamic>? data,
  ]) {
    return withSession(() async {
      final raw = await call('flw', 'manage', {
        'op': op,
        'data': jsonEncode(data ?? const <String, dynamic>{}),
      });
      if (raw['error'] != null) {
        throw FlwException('${raw['error']}');
      }
      final result = raw['result'];
      if (result is Map<String, dynamic>) return result;
      if (result is Map) return Map<String, dynamic>.from(result);
      return <String, dynamic>{};
    });
  }

  Future<FlwStatus> statusOp() async {
    final raw = await manage('status');
    return FlwStatus.fromJson(raw);
  }

  Future<FlwStatus> start() async {
    await manage('start');
    return statusOp();
  }

  Future<FlwStatus> stop() async {
    await manage('stop');
    return statusOp();
  }

  Future<FlwStatus> toggle() async {
    final before = await statusOp();
    if (before.online) {
      await manage('stop');
    } else {
      await manage('start');
    }
    return statusOp();
  }

  Future<FlwStatus> setBoot(bool on) async {
    await manage('boot', {'on': on});
    return statusOp();
  }

  Future<FlwStatus> setMode(String mode) async {
    final cur = await statusOp();
    await manage('save', {
      'mode': mode,
      'iface': cur.iface ?? 'br-lan',
      'devices': cur.devices ?? '',
      'scope': cur.scope ?? 'all',
      'daily': cur.daily,
      'autoheal': cur.autoheal ?? true,
      'interval': cur.interval ?? 600,
      'retry_interval': cur.retryInterval,
      'daily_hour': cur.dailyHour,
      'daily_minute': cur.dailyMinute,
      'game_watch': cur.gameWatch,
      'game_hold': cur.gameHold,
      'quiet': cur.quiet,
      'quiet_start': cur.quietStart,
      'quiet_end': cur.quietEnd,
      'stall_watch': cur.stallWatch,
      'stall_minutes': cur.stallMinutes,
      'boot': cur.boot,
    });
    return statusOp();
  }

  Future<Map<String, dynamic>> groups() => manage('groups');

  Future<void> choose(String group, String name) =>
      manage('choose', {'group': group, 'name': name});
}
