package tn.com.catering.identity.quoteagent;

/** The language model behind the quote agent: one system brief, one request, one JSON answer. */
public interface QuoteWriterClient {

    /** The model's answer, expected to be a JSON object. */
    String completeJson(String model, String system, String user);

    class WriterException extends RuntimeException {
        public WriterException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
