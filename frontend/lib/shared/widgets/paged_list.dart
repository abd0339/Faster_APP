import 'package:flutter/material.dart';
import '../../core/constants/api_constants.dart';
import '../../core/constants/app_colors.dart';
import '../../core/services/api_service.dart';
import 'app_toast.dart';

/// A long list that is loaded in parts: the newest rows first, older ones
/// when the user asks for them.
class PagedList {
  PagedList(this.path, {this.filter = const {}});

  final String path;
  final Map<String, dynamic> filter;
  List<dynamic> items = [];
  bool hasMore = false;

  static const pageSize = 50;
  static const _mostAtOnce = 500; // of the server

  // Loads can overlap; an older answer must not replace a newer one.
  int _loads = 0;
  int _shownLoad = 0;

  /// Loads the newest rows again, as many as are already shown.
  Future<void> refresh() async {
    final load = ++_loads;
    final limit = items.length.clamp(pageSize, _mostAtOnce);
    final rows = await _load({'limit': limit});
    if (load < _shownLoad) return;
    _shownLoad = load;
    items = rows;
    hasMore = rows.length == limit;
  }

  Future<void> loadOlder() async {
    if (items.isEmpty) return refresh();
    final rows =
        await _load({'limit': pageSize, 'before': (items.last as Map)['id']});
    final known = {for (final row in items) (row as Map)['id']};
    items = [
      ...items,
      ...rows.where((row) => !known.contains((row as Map)['id'])),
    ];
    hasMore = rows.length == pageSize;
  }

  Future<List<dynamic>> _load(Map<String, dynamic> query) async {
    final res = await ApiService.instance
        .get(path, queryParams: {...filter, ...query});
    final data = res.data;
    return data is List
        ? List.of(data)
        : List.of((data as Map?)?['content'] as List? ?? const []);
  }

  /// "50+" while there are more.
  String get count => hasMore ? '${items.length}+' : '${items.length}';
}

/// Totals over all orders of this driver or store, or null when they could not
/// be loaded: then the screen counts the orders it has.
Future<Map?> loadOrderSummary() async {
  try {
    return (await ApiService.instance.get(ApiConstants.ordersSummary)).data
        as Map?;
  } catch (_) {
    return null;
  }
}

/// The last row of a [PagedList] that has more.
class ShowOlderButton extends StatefulWidget {
  const ShowOlderButton({
    super.key,
    required this.list,
    required this.onLoaded,
  });

  final PagedList list;
  final VoidCallback onLoaded;

  @override
  State<ShowOlderButton> createState() => _ShowOlderButtonState();
}

class _ShowOlderButtonState extends State<ShowOlderButton> {
  bool _loading = false;

  Future<void> _load() async {
    setState(() => _loading = true);
    try {
      await widget.list.loadOlder();
      if (mounted) widget.onLoaded();
    } catch (e) {
      if (mounted) AppToast.error(context, ApiService.getErrorMessage(e));
    }
    if (mounted) setState(() => _loading = false);
  }

  @override
  Widget build(BuildContext context) => Center(
        child: TextButton(
          onPressed: _loading ? null : _load,
          style: TextButton.styleFrom(
            foregroundColor: AppColors.primary,
            minimumSize: const Size(120, 48),
          ),
          child: Text(_loading ? 'Loading...' : 'Show older'),
        ),
      );
}
