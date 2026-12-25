import 'package:flutter/widgets.dart';
import '../../core/services/websocket_service.dart';

/// For screens that follow live updates.
///
/// Updates sent while the phone was locked, showed another app or had no
/// connection never arrive, so the screen would stay old. It reloads when the
/// app is back in front, and when the connection is back.
mixin RefreshAfterGap<T extends StatefulWidget> on State<T> {
  late final AppLifecycleListener _lifecycle;

  void refreshAfterGap();

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: refreshAfterGap);
    WebSocketService.instance.reconnected.addListener(refreshAfterGap);
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    WebSocketService.instance.reconnected.removeListener(refreshAfterGap);
    super.dispose();
  }
}
