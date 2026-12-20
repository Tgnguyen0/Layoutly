package com.tgnguyen.layoutlybe.model.ir;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class StyleSpec {
    String backgroundColor;
    String backgroundGradient;
    String borderColor;
    Double borderWidth;
    Double opacity;
    Double cornerRadius;
    String fontFamily;
    Double fontSize;
    Double fontWeight;
    Double lineHeight;
    Double letterSpacing;
    String textAlign;
    String textAutoResize;
    String fontStyle;
    String textCase;
    List<Double> cornerRadii;
    List<ShadowSpec> shadows;
    Boolean clipsContent;
    Boolean visible;
    /** Hash anh (Figma imageRef) cua fill IMAGE dau tien dang hien; dung de phan biet anh khac nhau cung ten layer. */
    String imageRef;
}
