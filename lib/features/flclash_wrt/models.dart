enum FlwEndpointKind { lan, remote }

class FlwEndpoint {
  const FlwEndpoint({
    required this.host,
    this.scheme = 'http',
    this.port,
    this.kind = FlwEndpointKind.lan,
  });

  final String host;
  final String scheme;
  final int? port;
  final FlwEndpointKind kind;

  String get label => kind == FlwEndpointKind.lan ? '内网' : '外网';

  String get display {
    final defaultPort = scheme == 'https' ? 443 : 80;
    final showPort = port != null && port != defaultPort;
    final authority = showPort ? '$host:$port' : host;
    if (scheme == 'https' || scheme == 'http') {
      return '$scheme://$authority';
    }
    return authority;
  }

  /// Accepts `192.168.6.1`, `host:8080`, or `https://example.com`.
  static FlwEndpoint? parse(String raw, FlwEndpointKind kind) {
    final text = raw.trim();
    if (text.isEmpty) return null;

    if (text.contains('://')) {
      final uri = Uri.tryParse(text);
      if (uri == null || uri.host.isEmpty) return null;
      final scheme = uri.scheme.isEmpty
          ? (kind == FlwEndpointKind.remote ? 'https' : 'http')
          : uri.scheme;
      return FlwEndpoint(
        host: uri.host,
        scheme: scheme == 'https' ? 'https' : 'http',
        port: uri.hasPort ? uri.port : null,
        kind: kind,
      );
    }

    var host = text;
    int? port;
    final colon = text.lastIndexOf(':');
    if (colon > 0 && !text.contains(']')) {
      final maybePort = int.tryParse(text.substring(colon + 1));
      if (maybePort != null) {
        host = text.substring(0, colon);
        port = maybePort;
      }
    }
    if (host.isEmpty) return null;

    final scheme = kind == FlwEndpointKind.remote ? 'https' : 'http';
    return FlwEndpoint(host: host, scheme: scheme, port: port, kind: kind);
  }
}

class FlwStatus {
  const FlwStatus({
    required this.mode,
    required this.online,
    required this.boot,
    required this.ready,
    required this.subscription,
    this.version,
    this.iface,
    this.devices,
    this.scope,
    this.autoheal,
    this.interval,
    this.up = 0,
    this.down = 0,
    this.count = 0,
    this.healthText,
    this.healthLevel,
    this.jobText,
    this.daily = true,
    this.retryInterval = 'recommend',
    this.dailyHour = 4,
    this.dailyMinute = 17,
    this.gameWatch = true,
    this.gameHold = 20,
    this.quiet = false,
    this.quietStart = '19:00',
    this.quietEnd = '23:00',
    this.stallWatch = true,
    this.stallMinutes = 30,
    this.raw = const {},
  });

  factory FlwStatus.fromJson(Map<String, dynamic> json) {
    final health = json['health'];
    final job = json['job'];
    return FlwStatus(
      mode: '${json['mode'] ?? 'smart'}',
      online: json['online'] == true,
      boot: json['boot'] == true,
      ready: json['ready'] == true,
      subscription: json['subscription'] == true,
      version: json['version']?.toString(),
      iface: json['iface']?.toString(),
      devices: json['devices']?.toString(),
      scope: json['scope']?.toString(),
      autoheal: json['autoheal'] == true,
      interval: json['interval'] is num ? (json['interval'] as num).toInt() : null,
      up: json['up'] is num ? (json['up'] as num).toInt() : 0,
      down: json['down'] is num ? (json['down'] as num).toInt() : 0,
      count: json['count'] is num ? (json['count'] as num).toInt() : 0,
      healthText: health is Map ? health['text']?.toString() : null,
      healthLevel: health is Map ? health['level']?.toString() : null,
      jobText: job is Map ? job['text']?.toString() : null,
      daily: json['daily'] != false,
      retryInterval: '${json['retry_interval'] ?? 'recommend'}',
      dailyHour: json['daily_hour'] is num ? (json['daily_hour'] as num).toInt() : 4,
      dailyMinute: json['daily_minute'] is num
          ? (json['daily_minute'] as num).toInt()
          : 17,
      gameWatch: json['game_watch'] != false,
      gameHold: json['game_hold'] is num ? (json['game_hold'] as num).toInt() : 20,
      quiet: json['quiet'] == true,
      quietStart: '${json['quiet_start'] ?? '19:00'}',
      quietEnd: '${json['quiet_end'] ?? '23:00'}',
      stallWatch: json['stall_watch'] != false,
      stallMinutes: json['stall_minutes'] is num
          ? (json['stall_minutes'] as num).toInt()
          : 30,
      raw: Map<String, dynamic>.from(json),
    );
  }

  final String mode;
  final bool online;
  final bool boot;
  final bool ready;
  final bool subscription;
  final String? version;
  final String? iface;
  final String? devices;
  final String? scope;
  final bool? autoheal;
  final int? interval;
  final int up;
  final int down;
  final int count;
  final String? healthText;
  final String? healthLevel;
  final String? jobText;
  final bool daily;
  final String retryInterval;
  final int dailyHour;
  final int dailyMinute;
  final bool gameWatch;
  final int gameHold;
  final bool quiet;
  final String quietStart;
  final String quietEnd;
  final bool stallWatch;
  final int stallMinutes;
  final Map<String, dynamic> raw;

  String get modeLabel => switch (mode) {
    'smart' => '智能自适应',
    'rule' => '订阅原规则',
    'global' => '全局代理',
    'direct' => '全部直连',
    _ => mode,
  };
}

class FlwDetectResult {
  const FlwDetectResult({
    required this.detected,
    this.online = false,
    this.reason,
    this.status,
    this.via,
  });

  final bool detected;
  final bool online;
  final String? reason;
  final FlwStatus? status;
  final FlwEndpointKind? via;
}

class FlwConnection {
  const FlwConnection({
    required this.host,
    this.remoteHost = '',
    this.username = 'root',
    this.password = '',
    this.scheme = 'http',
    this.port,
    this.remoteScheme = 'https',
    this.remotePort,
  });

  /// LAN host or URL fragment (内网).
  final String host;

  /// External host or URL (外网), e.g. Cloudflare Tunnel hostname.
  final String remoteHost;
  final String username;
  final String password;
  final String scheme;
  final int? port;
  final String remoteScheme;
  final int? remotePort;

  bool get isConfigured =>
      password.isNotEmpty &&
      (host.trim().isNotEmpty || remoteHost.trim().isNotEmpty);

  List<FlwEndpoint> get endpoints {
    final list = <FlwEndpoint>[];
    final lanRaw = host.trim();
    if (lanRaw.isNotEmpty) {
      final parsed = FlwEndpoint.parse(lanRaw, FlwEndpointKind.lan);
      if (parsed != null) {
        // Prefer explicit scheme/port when the field is a plain host.
        if (!lanRaw.contains('://')) {
          list.add(
            FlwEndpoint(
              host: parsed.host,
              scheme: scheme == 'https' ? 'https' : 'http',
              port: port ?? parsed.port,
              kind: FlwEndpointKind.lan,
            ),
          );
        } else {
          list.add(parsed);
        }
      }
    }
    final remoteRaw = remoteHost.trim();
    if (remoteRaw.isNotEmpty) {
      final parsed = FlwEndpoint.parse(remoteRaw, FlwEndpointKind.remote);
      if (parsed != null) {
        if (!remoteRaw.contains('://')) {
          list.add(
            FlwEndpoint(
              host: parsed.host,
              scheme: remoteScheme == 'http' ? 'http' : 'https',
              port: remotePort ?? parsed.port,
              kind: FlwEndpointKind.remote,
            ),
          );
        } else {
          list.add(parsed);
        }
      }
    }
    return list;
  }

  FlwConnection forEndpoint(FlwEndpoint endpoint) {
    return FlwConnection(
      host: endpoint.host,
      remoteHost: remoteHost,
      username: username,
      password: password,
      scheme: endpoint.scheme,
      port: endpoint.port,
      remoteScheme: remoteScheme,
      remotePort: remotePort,
    );
  }

  FlwConnection copyWith({
    String? host,
    String? remoteHost,
    String? username,
    String? password,
    String? scheme,
    int? port,
    String? remoteScheme,
    int? remotePort,
    bool clearPort = false,
    bool clearRemotePort = false,
  }) {
    return FlwConnection(
      host: host ?? this.host,
      remoteHost: remoteHost ?? this.remoteHost,
      username: username ?? this.username,
      password: password ?? this.password,
      scheme: scheme ?? this.scheme,
      port: clearPort ? null : (port ?? this.port),
      remoteScheme: remoteScheme ?? this.remoteScheme,
      remotePort: clearRemotePort ? null : (remotePort ?? this.remotePort),
    );
  }

  /// Apply a UI address field for LAN or remote; accepts plain host or URL.
  FlwConnection withAddressInput(String raw, FlwEndpointKind kind) {
    final parsed = FlwEndpoint.parse(raw, kind);
    if (kind == FlwEndpointKind.lan) {
      if (parsed == null) {
        return copyWith(host: raw.trim(), clearPort: true);
      }
      return copyWith(
        host: parsed.host,
        scheme: parsed.scheme,
        port: parsed.port,
        clearPort: parsed.port == null,
      );
    }
    if (parsed == null) {
      return copyWith(remoteHost: raw.trim(), clearRemotePort: true);
    }
    return copyWith(
      remoteHost: parsed.host,
      remoteScheme: parsed.scheme,
      remotePort: parsed.port,
      clearRemotePort: parsed.port == null,
    );
  }

  String get lanDisplay {
    if (host.trim().isEmpty) return '';
    for (final ep in endpoints) {
      if (ep.kind == FlwEndpointKind.lan) return ep.display;
    }
    return host;
  }

  String get remoteDisplay {
    if (remoteHost.trim().isEmpty) return '';
    for (final ep in endpoints) {
      if (ep.kind == FlwEndpointKind.remote) return ep.display;
    }
    return remoteHost;
  }

  Map<String, dynamic> toJson() => {
    'host': host,
    'remoteHost': remoteHost,
    'username': username,
    'password': password,
    'scheme': scheme,
    'remoteScheme': remoteScheme,
    if (port != null) 'port': port,
    if (remotePort != null) 'remotePort': remotePort,
  };

  factory FlwConnection.fromJson(Map<String, dynamic> json) {
    return FlwConnection(
      host: '${json['host'] ?? ''}',
      remoteHost: '${json['remoteHost'] ?? json['wanHost'] ?? ''}',
      username: '${json['username'] ?? 'root'}',
      password: '${json['password'] ?? ''}',
      scheme: '${json['scheme'] ?? 'http'}',
      remoteScheme: '${json['remoteScheme'] ?? 'https'}',
      port: json['port'] is num ? (json['port'] as num).toInt() : null,
      remotePort: json['remotePort'] is num
          ? (json['remotePort'] as num).toInt()
          : null,
    );
  }
}
