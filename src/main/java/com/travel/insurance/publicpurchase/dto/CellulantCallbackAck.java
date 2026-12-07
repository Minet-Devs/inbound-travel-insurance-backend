package com.travel.insurance.publicpurchase.dto;

/** The acknowledgement Tingg expects: 183 = processed, 180 = not processed. */
public record CellulantCallbackAck(
        String checkoutRequestID,
        String merchantTransactionID,
        String statusCode,
        String statusDescription,
        String receiptNumber) {

    public static CellulantCallbackAck processed(String checkoutRequestId, String merchantTransactionId,
                                                 String receiptNumber) {
        return new CellulantCallbackAck(checkoutRequestId, merchantTransactionId, "183",
                "Payment processed successfully", receiptNumber);
    }

    public static CellulantCallbackAck rejected(String checkoutRequestId, String merchantTransactionId,
                                                String description) {
        return new CellulantCallbackAck(checkoutRequestId, merchantTransactionId, "180", description, "");
    }
}
