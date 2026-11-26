//! Native Android FFI bridge for Otium Scanner.
//! Dedicated solely to high-speed document scanning:
//! edge detection, perspective warp, deskew, book dewarp, and image filters.

use std::io::Cursor;
use image::codecs::jpeg::JpegEncoder;

uniffi::setup_scaffolding!();

#[derive(uniffi::Error, thiserror::Error, Debug)]
pub enum BridgeError {
    #[error("Image processing error: {msg}")]
    ImageProcessing { msg: String },
}

#[derive(uniffi::Record, Clone, Copy, Debug)]
pub struct CornerPoints {
    pub top_left_x: f32,
    pub top_left_y: f32,
    pub top_right_x: f32,
    pub top_right_y: f32,
    pub bottom_right_x: f32,
    pub bottom_right_y: f32,
    pub bottom_left_x: f32,
    pub bottom_left_y: f32,
}

#[derive(uniffi::Record, Clone, Copy, Debug)]
pub struct DetectedDocumentRecord {
    pub corners: CornerPoints,
    pub confidence: f32,
}

fn encode_jpeg_92(img: &image::DynamicImage) -> Result<Vec<u8>, BridgeError> {
    let mut output_bytes = Cursor::new(Vec::new());
    let mut encoder = JpegEncoder::new_with_quality(&mut output_bytes, 92);
    encoder
        .encode_image(img)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;
    Ok(output_bytes.into_inner())
}

#[uniffi::export]
pub fn bridge_detect_document_edges(image_bytes: Vec<u8>) -> Option<DetectedDocumentRecord> {
    let dyn_img = image::load_from_memory(&image_bytes).ok()?;
    let detected = otium_scanner::detector::detect_document_quad(&dyn_img)?;
    Some(DetectedDocumentRecord {
        corners: CornerPoints {
            top_left_x: detected.quad.top_left.x,
            top_left_y: detected.quad.top_left.y,
            top_right_x: detected.quad.top_right.x,
            top_right_y: detected.quad.top_right.y,
            bottom_right_x: detected.quad.bottom_right.x,
            bottom_right_y: detected.quad.bottom_right.y,
            bottom_left_x: detected.quad.bottom_left.x,
            bottom_left_y: detected.quad.bottom_left.y,
        },
        confidence: detected.confidence,
    })
}

#[uniffi::export]
pub fn bridge_warp_and_filter(
    image_bytes: Vec<u8>,
    corners: CornerPoints,
    filter_mode: String,
) -> Result<Vec<u8>, BridgeError> {
    let dyn_img = image::load_from_memory(&image_bytes)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;

    let quad = otium_scanner::geometry::QuadCorners::new(
        otium_scanner::geometry::Point2D::new(corners.top_left_x, corners.top_left_y),
        otium_scanner::geometry::Point2D::new(corners.top_right_x, corners.top_right_y),
        otium_scanner::geometry::Point2D::new(corners.bottom_right_x, corners.bottom_right_y),
        otium_scanner::geometry::Point2D::new(corners.bottom_left_x, corners.bottom_left_y),
    );

    let warped_rgba = otium_scanner::processor::DocumentScanner::warp_perspective(&dyn_img, &quad, None)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;

    match filter_mode.as_str() {
        "magic_color" => {
            let filtered = otium_scanner::processor::DocumentScanner::magic_color_filter(&warped_rgba);
            encode_jpeg_92(&image::DynamicImage::ImageRgba8(filtered))
        }
        "clean_white" => {
            let cleaned = otium_scanner::processor::DocumentScanner::clean_document_filter(&warped_rgba, 1.2);
            encode_jpeg_92(&image::DynamicImage::ImageLuma8(cleaned))
        }
        "bw" => {
            let cleaned = otium_scanner::processor::DocumentScanner::clean_document_filter(&warped_rgba, 2.2);
            encode_jpeg_92(&image::DynamicImage::ImageLuma8(cleaned))
        }
        _ => encode_jpeg_92(&image::DynamicImage::ImageRgba8(warped_rgba)),
    }
}

#[uniffi::export]
pub fn bridge_warp_document(
    image_bytes: Vec<u8>,
    corners: CornerPoints,
    target_width: Option<u32>,
    target_height: Option<u32>,
) -> Result<Vec<u8>, BridgeError> {
    let dyn_img = image::load_from_memory(&image_bytes)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;

    let quad = otium_scanner::geometry::QuadCorners::new(
        otium_scanner::geometry::Point2D::new(corners.top_left_x, corners.top_left_y),
        otium_scanner::geometry::Point2D::new(corners.top_right_x, corners.top_right_y),
        otium_scanner::geometry::Point2D::new(corners.bottom_right_x, corners.bottom_right_y),
        otium_scanner::geometry::Point2D::new(corners.bottom_left_x, corners.bottom_left_y),
    );

    let target_dims = match (target_width, target_height) {
        (Some(w), Some(h)) if w > 0 && h > 0 => Some((w, h)),
        _ => None,
    };

    let warped_rgba = otium_scanner::processor::DocumentScanner::warp_perspective(&dyn_img, &quad, target_dims)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;

    encode_jpeg_92(&image::DynamicImage::ImageRgba8(warped_rgba))
}

#[uniffi::export]
pub fn bridge_deskew_and_clean(image_bytes: Vec<u8>) -> Result<Vec<u8>, BridgeError> {
    let dyn_img = image::load_from_memory(&image_bytes)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;
    let rgba = dyn_img.to_rgba8();
    let deskewed = otium_scanner::processor::DocumentScanner::deskew_rgba(&rgba);
    let cleaned = otium_scanner::processor::DocumentScanner::remove_margin_fingers(&deskewed);
    encode_jpeg_92(&image::DynamicImage::ImageRgba8(cleaned))
}

#[uniffi::export]
pub fn bridge_dewarp_book(image_bytes: Vec<u8>) -> Result<Vec<u8>, BridgeError> {
    let dyn_img = image::load_from_memory(&image_bytes)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;
    let rgba = dyn_img.to_rgba8();
    let dewarped = otium_scanner::processor::DocumentScanner::dewarp_book_rgba(&rgba);
    encode_jpeg_92(&image::DynamicImage::ImageRgba8(dewarped))
}

#[uniffi::export]
pub fn bridge_apply_scan_filter(
    image_bytes: Vec<u8>,
    filter_mode: String,
) -> Result<Vec<u8>, BridgeError> {
    if filter_mode == "original" {
        return Ok(image_bytes);
    }

    let dyn_img = image::load_from_memory(&image_bytes)
        .map_err(|e| BridgeError::ImageProcessing { msg: e.to_string() })?;
    let rgba = dyn_img.to_rgba8();

    match filter_mode.as_str() {
        "magic_color" => {
            let filtered = otium_scanner::processor::DocumentScanner::magic_color_filter(&rgba);
            encode_jpeg_92(&image::DynamicImage::ImageRgba8(filtered))
        }
        "clean_white" => {
            let cleaned_gray = otium_scanner::processor::DocumentScanner::clean_document_filter(&rgba, 1.2);
            encode_jpeg_92(&image::DynamicImage::ImageLuma8(cleaned_gray))
        }
        "bw" => {
            let cleaned_gray = otium_scanner::processor::DocumentScanner::clean_document_filter(&rgba, 2.2);
            encode_jpeg_92(&image::DynamicImage::ImageLuma8(cleaned_gray))
        }
        _ => Ok(image_bytes),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use image::ImageFormat;

    #[test]
    fn test_bridge_scan_filters_pipeline() {
        let img = image::RgbaImage::from_pixel(100, 100, image::Rgba([220, 180, 120, 255]));
        let mut raw_bytes = Cursor::new(Vec::new());
        image::DynamicImage::ImageRgba8(img).write_to(&mut raw_bytes, ImageFormat::Png).unwrap();
        let input_bytes = raw_bytes.into_inner();

        let magic = bridge_apply_scan_filter(input_bytes.clone(), "magic_color".to_string()).expect("magic_color");
        assert!(!magic.is_empty());

        let clean = bridge_apply_scan_filter(input_bytes.clone(), "clean_white".to_string()).expect("clean_white");
        assert!(!clean.is_empty());

        let bw = bridge_apply_scan_filter(input_bytes, "bw".to_string()).expect("bw");
        assert!(!bw.is_empty());
    }
}
