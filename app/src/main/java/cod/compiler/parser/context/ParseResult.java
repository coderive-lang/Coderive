package cod.compiler.parser.context;

import cod.bytecode.Function;

import cod.error.ParseError;

/** Represents the result of a parsing operation, including the new parser context snapshot. */
public class ParseResult<T> {
  private final T value;
  private final ParserContext context;
  private final ParseError error;

  private ParseResult(T value, ParserContext context, ParseError error) {
    this.value = value;
    this.context = context;
    this.error = error;
  }

  public static <T> ParseResult<T> success(T value, ParserContext context) {
    return new ParseResult<>(value, context, null);
  }

  public static <T> ParseResult<T> failure(ParseError error, ParserContext context) {
    return new ParseResult<>(null, context, error);
  }

  public boolean isSuccess() {
    return error == null;
  }

  public boolean isFailure() {
    return error != null;
  }

  public T getValue() {
    if (error != null) {
      throw new IllegalStateException("Cannot get value from failed result: " + error);
    }
    return value;
  }

  public ParserContext getContext() {
    return context;
  }

  public ParseError getError() {
    return error;
  }
}
