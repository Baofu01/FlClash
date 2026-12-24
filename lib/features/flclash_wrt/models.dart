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
  });

  final bool detected;
  final bool online;
  final String? reason;
  final FlwStatus? status;
}

class FlwConnection {
  const FlwConnection({
    required this.host,
    this.username = 'root',
    this.password = '',
    this.scheme = 'http',
    this.port,
  });

  final String host;
  final String username;
  final String password;
  final String scheme;
  final int? port;

  FlwConnection copyWith({
    String? host,
    String? username,
    String? password,
    String? scheme,
    int? port,
  }) {
    return FlwConnection(
      host: host ?? this.host,
      username: username ?? this.username,
      password: password ?? this.password,
      scheme: scheme ?? this.scheme,
      port: port ?? this.port,
    );
  }

  Map<String, dynamic> toJson() => {
    'host': host,
    'username': username,
    'password': password,
    'scheme': scheme,
    if (port != null) 'port': port,
  };

  factory FlwConnection.fromJson(Map<String, dynamic> json) {
    return FlwConnection(
      host: '${json['host'] ?? ''}',
      username: '${json['username'] ?? 'root'}',
      password: '${json['password'] ?? ''}',
      scheme: '${json['scheme'] ?? 'http'}',
      port: json['port'] is num ? (json['port'] as num).toInt() : null,
    );
  }
}
