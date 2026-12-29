/// Answers of `GET /api/orders/{id}/chat`, as the server gives them.
Map<String, dynamic> chatMessageJson(int id, String text,
        {int from = 3, String? clientId}) =>
    {
      'id': id,
      'senderId': from,
      'clientId': clientId ?? 'client-id-$id',
      'text': text,
      'sentAt': '2026-12-29T10:00:00Z',
    };

/// The reader is user 9, the driver is user 3.
Map<String, dynamic> chatJson({
  int orderId = 42,
  int driverId = 3,
  bool open = true,
  String otherName = 'Ali',
  List<Map<String, dynamic>> messages = const [],
  int otherRead = 0,
  int unread = 0,
}) =>
    open
        ? {
            'open': true,
            'topic': '/topic/chat/$orderId/$driverId',
            'me': 9,
            'otherName': otherName,
            'messages': messages,
            'otherRead': otherRead,
            'unread': unread,
          }
        : {'open': false, 'messages': <dynamic>[], 'unread': 0};
