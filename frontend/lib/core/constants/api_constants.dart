import '../constants/app_config.dart';

class ApiConstants {
  ApiConstants._();

  // ─── Base URL ─────────────────────────────────────
  // See AppConfig.backendUrl
  // Dev:  BACKEND_URL=http://localhost:8080
  // Prod: BACKEND_URL=https://your-domain.com
  static String get baseUrl => AppConfig.backendUrl;

  // ─── WebSocket URL ────────────────────────────────
  // Same host as REST API, /ws path
  static String get wsUrl => '${AppConfig.backendUrl}/ws';

  // ─── Auth ─────────────────────────────────────────
  static const String register = '/api/auth/register';

  // ─── Push notifications (Phase 4 — FCM) ──────────
  static const String registerDevice = '/api/devices/register';
  static const String unregisterDevice = '/api/devices/unregister';
  static const String login = '/api/auth/login';
  static const String verifyOtp = '/api/auth/verify-otp';
  static const String resendOtp = '/api/auth/resend-otp';
  static const String forgotPassword = '/api/auth/forgot-password';
  static const String resetPassword = '/api/auth/reset-password';
  static const String currentUser = '/api/users/me';
  static const String deleteAccount = '/api/users/me/delete';
  static const String changeName = '/api/users/me/name';
  static const String myPhoto = '/api/users/me/photo';
  static const String resendEmailVerification = '/api/users/me/verify-email';
  // M5: revokes the token server-side so it stops working straight
  // away rather than staying valid for the rest of its 10-day life.
  static const String logout = '/api/auth/logout';

  // ─── Merchant ─────────────────────────────────────
  static const String categories = '/api/merchant/categories';
  static const String items = '/api/merchant/items';
  static const String schedule = '/api/merchant/schedule';
  static const String offers = '/api/merchant/offers';
  static const String storePage = '/api/merchant/store';
  static const String storeCover = '/api/merchant/store/cover';
  static const String scheduleBulk = '/api/merchant/schedule/bulk';
  static const String merchantLocation = '/api/merchant/location';
  static const String customerLookup = '/api/merchant/customer/lookup';

  // ─── Driver ───────────────────────────────────────
  static const String driverOnline = '/api/driver/online';
  static const String driverOffline = '/api/driver/offline';
  static const String driverLocation = '/api/driver/location';
  static const String driverMode = '/api/driver/mode';
  static const String driverStatus = '/api/driver/status';

  // Driver document upload/view — docType is one of
  // PROFILE_PHOTO / NATIONAL_ID / LICENSE_FRONT / LICENSE_BACK
  static String driverDocumentUpload(String docType) =>
      '/api/driver/documents/$docType';
  static String driverDocumentView(String docType) =>
      '/api/driver/documents/$docType';

  // Admin viewing a specific driver's document
  static String adminDriverDocumentView(int driverId, String docType) =>
      '/api/admin/drivers/$driverId/documents/$docType';

  // ─── Orders ───────────────────────────────────────
  // H5: address search now goes through OUR backend, which holds
  // the Google key server-side. The key is no longer in this app.
  static const String placesAutocomplete = '/api/places/autocomplete';
  static const String placesDetails = '/api/places/details';

  static const String orders = '/api/orders';

  // Coordinates-only delivery fee quote — used by the Direct
  // Delivery form to show the real distance-based fee before
  // the customer confirms.
  static const String quoteDeliveryFee = '/api/orders/quote-delivery-fee';

  // Real fare per vehicle for a trip, shown before the customer confirms.
  static const String quoteRide = '/api/orders/quote-ride';

  // Customer cancels their own order: any time until a driver accepts. The
  // server enforces it, the app only hides the button.
  static String cancelOrder(int orderId) => '/api/orders/$orderId/cancel';
  // Takes a cancelled order off the caller's own list.
  static String hideOrder(int orderId) => '/api/orders/$orderId/hide';
  static const String driverRating = '/api/driver/rating';

  static const String merchantOrders = '/api/orders/merchant';
  static const String driverOrders = '/api/orders/driver';
  static const String activeOrders = '/api/orders/driver/active';
  static const String customerOrders = '/api/orders/customer';

  // Totals over all orders of a driver or a store.
  static const String ordersSummary = '/api/orders/summary';

  // ─── Ledger ───────────────────────────────────────
  static const String myLedger = '/api/ledger/my';
  static const String myDebt = '/api/ledger/my/debt';

  // ─── Admin ────────────────────────────────────────
  static const String adminStats = '/api/admin/stats';
  static const String adminUsers = '/api/admin/users';
  static const String adminDrivers = '/api/admin/drivers';
  static const String adminOrders = '/api/admin/orders';
  static const String adminLedger = '/api/admin/ledger';
  static const String adminLedgerSummary = '/api/admin/ledger/summary';

  // NEW — Feedback tab
  static const String adminFeedback = '/api/admin/feedback';
  static const String adminFeedbackUnresolved =
      '/api/admin/feedback/unresolved';
  static String adminResolveFeedback(int id) =>
      '/api/admin/feedback/$id/resolve';
  static const String adminRevenue = '/api/admin/revenue';
  static const String adminDriversPending = '/api/admin/drivers/pending';
  static const String adminDriversBlocked = '/api/admin/drivers/blocked';
  static const String adminMerchants = '/api/admin/merchants';
  static const String adminOrdersDisputed = '/api/admin/orders/disputed';
  static const String adminOrdersPriceFlagged =
      '/api/admin/orders/price-flagged';
  static const String adminOrdersDistanceFlagged =
      '/api/admin/orders/distance-flagged';

  // ─── Admin — dynamic ──────────────────────────────
  static String adminUserById(int id) => '/api/admin/users/$id';
  static String adminBlockUser(int id) => '/api/admin/users/$id/block';
  static String adminUserName(int id) => '/api/admin/users/$id/name';
  static String adminUserPhoto(int id) => '/api/admin/users/$id/photo';
  static String adminUserCover(int id) => '/api/admin/users/$id/cover';
  static String adminReview(int id, {required bool hidden}) =>
      '/api/admin/feedback/$id/review?hidden=$hidden';
  static String adminUnblockUser(int id) => '/api/admin/users/$id/unblock';
  static String adminDeactivateUser(int id) =>
      '/api/admin/users/$id/deactivate';
  static String adminApproveDriver(int id) => '/api/admin/drivers/$id/approve';
  static String adminRejectDriver(int id) => '/api/admin/drivers/$id/reject';
  static String adminDriverDebt(int id) => '/api/admin/drivers/$id/debt';
  static String adminSettleDriver(int id) => '/api/admin/drivers/$id/settle';
  static String adminSettleMerchant(int id) =>
      '/api/admin/merchants/$id/settle';
  static String adminResolveOrder(int id, String resolution) =>
      '/api/admin/orders/$id/resolve?resolution=$resolution';
  static String adminDriverLedger(int id) => '/api/admin/ledger/driver/$id';
  static String adminMerchantLedger(int id) => '/api/admin/ledger/merchant/$id';
  static String adminOrderById(int id) => '/api/admin/orders/$id';

  // ─── Exchange rate ────────────────────────────────
  static const String exchangeRate = '/api/exchange-rate';
  static const String adminExchangeRate = '/api/admin/exchange-rate';

  // ─── Map pictures ─────────────────────────────────
  static const String mapSource = '/api/map-source';

  // ─── Public ───────────────────────────────────────
  static String storeMenu(int merchantId) => '/api/store/$merchantId/menu';
  static const String browseStores = '/api/store/browse';
  static String storeDetails(int merchantId) =>
      '/api/store/$merchantId/details';
  static String storeReviews(int merchantId) =>
      '/api/store/$merchantId/reviews';

  // ─── Reviews of a store (signed in) ───────────────
  static String reviewStore(int merchantId) =>
      '/api/store-reviews/store/$merchantId';
  static String canReviewStore(int merchantId) =>
      '/api/store-reviews/store/$merchantId/allowed';
  static String reviewById(int id) => '/api/store-reviews/$id';
  static String reportReview(int id) => '/api/store-reviews/$id/report';
  // Human-facing page URL (served by Flutter itself)
  static String trackOrder(String code) => '/tracking/public/$code';

  // NEW — the JSON data endpoints PublicTrackingScreen calls.
  // Moved off /tracking/public/** since that path is now the
  // human page URL, served by the Flutter SPA via nginx.
  static String publicTrackingData(String code) => '/api/tracking/public/$code';
  static String publicTrackingLocation(String code) =>
      '/api/tracking/public/$code/location';

  static String orderById(int id) => '/api/orders/$id';

  static String orderOverview(int id) => '/api/orders/$id/overview';
  static String sharePhone(int id) => '/api/orders/$id/share-phone';
  static String reviewOrderStore(int id) => '/api/orders/$id/reviews/store';
  static String reviewOrderDriver(int id) => '/api/orders/$id/reviews/driver';

  // ─── Chat of an order ─────────────────────────────
  static String orderChat(int id) => '/api/orders/$id/chat';
  static String orderChatRead(int id) => '/api/orders/$id/chat/read';
  static String adminOrderChat(int id) => '/api/admin/orders/$id/chat';

  // The registered-customer twin of publicTrackingLocation above — for
  // an order whose offlineCustomerPhone matches the logged-in user's own
  // phone (reached via the "incoming delivery" push notification, not
  // the customer's own order list, since this is an O2O order placed on
  // their behalf, not through their own cart).
  static String confirmMyLocation(int orderId) =>
      '/api/orders/$orderId/confirm-my-location';

  // ─── Dynamic ──────────────────────────────────────
  static String orderAccept(int id) => '/api/orders/$id/accept';
  static String orderStatus(int id) => '/api/orders/$id/status';
  static String driverPosition(int id) => '/api/orders/$id/driver-location';
  static String orderRoute(int id) => '/api/orders/$id/route';
  static String itemToggle(int id) => '/api/merchant/items/$id/toggle';
  static String itemSnooze(int id) => '/api/merchant/items/$id/snooze';
  static String itemUnsnooze(int id) => '/api/merchant/items/$id/unsnooze';
  static String itemImage(int id) => '/api/merchant/items/$id/image';
  static String categoryById(int id) => '/api/merchant/categories/$id';
  static String offerById(int id) => '/api/merchant/offers/$id';
  static String blockUser(int id) => '/api/admin/users/$id/block';
  static String unblockUser(int id) => '/api/admin/users/$id/unblock';
  static String settleDriver(int id) => '/api/admin/drivers/$id/settle';
  static String placeOrder(int merchantId) => '/api/orders';
  static String applyOffer(int orderId, int offerId) =>
      '/api/orders/$orderId/offer/$offerId';
  static String customerOrderById(int id) => '/api/orders/$id';

  // ─── WebSocket topics ─────────────────────────────
  static String orderTopic(int id) => '/topic/order/$id';
  static String driverPositionTopic(int id) => '/topic/driver-position/$id';
  static String driverTopic(int id) => '/topic/driver/$id';
  static String merchantTopic(int id) => '/topic/merchant/$id';
}
