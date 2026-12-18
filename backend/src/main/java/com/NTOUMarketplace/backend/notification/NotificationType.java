package com.NTOUMarketplace.backend.notification;

// 共用通知類型，資料欄位保留字串以相容舊資料
public enum NotificationType {
    ORDER_PLACED,
    BID_PLACED, BID_UPDATED, AUCTION_LOST,
    AUCTION_WON,
    AUCTION_ENDED,
    REPORT_RECEIVED, REPORT_REJECTED, REPORT_CONFIRMED,
    MEMBER_WARNED, TRADING_SUSPENDED, TRADING_RESTORED,
    CHAT_MESSAGE,
    SYSTEM
}
