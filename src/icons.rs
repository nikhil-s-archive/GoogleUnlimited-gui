use eframe::egui::{
    pos2, Align2, Color32, CornerRadius, FontId, Painter, Pos2, Rect, Shape, Stroke, StrokeKind,
    Vec2,
};

/// Crisp, balanced vector icons drawn directly via egui's Painter (zero font/glyph bugs).
pub fn draw_media_stack(p: &Painter, rect: Rect, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    let front = Rect::from_min_max(
        pos2(rect.left() + 1.0, rect.top() + 3.5),
        pos2(rect.right() - 1.0, rect.bottom() - 1.0),
    );
    p.rect_stroke(front, CornerRadius::same(2), s, StrokeKind::Middle);
    p.line_segment(
        [
            pos2(front.left() + 2.2, front.top() - 2.4),
            pos2(front.right() - 2.2, front.top() - 2.4),
        ],
        s,
    );
    let b = front.bottom() - 2.4;
    p.line_segment(
        [pos2(front.left() + 2.4, b), pos2(front.left() + 5.6, b - 4.2)],
        s,
    );
    p.line_segment(
        [pos2(front.left() + 5.6, b - 4.2), pos2(front.left() + 8.6, b - 1.5)],
        s,
    );
    p.line_segment(
        [pos2(front.left() + 8.6, b - 1.5), pos2(front.right() - 2.2, b)],
        s,
    );
    p.circle_filled(pos2(front.right() - 3.6, front.top() + 3.4), 1.1, color);
}

pub fn draw_clock_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    p.circle_stroke(center, r, s);
    p.line_segment([center, center + Vec2::new(0.0, -r * 0.52)], s);
    p.line_segment([center, center + Vec2::new(r * 0.42, r * 0.22)], s);
}

pub fn draw_film_icon(p: &Painter, rect: Rect, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    let r = rect.shrink(1.5);
    p.rect_stroke(r, CornerRadius::same(2), s, StrokeKind::Middle);
    let top_y = r.top() + r.height() * 0.34;
    p.line_segment([pos2(r.left(), top_y), pos2(r.right(), top_y)], s);
    p.line_segment(
        [pos2(r.left() + r.width() * 0.34, r.top()), pos2(r.left() + r.width() * 0.20, top_y)],
        s,
    );
    p.line_segment(
        [pos2(r.left() + r.width() * 0.72, r.top()), pos2(r.left() + r.width() * 0.58, top_y)],
        s,
    );
}

pub fn draw_folder_icon(p: &Painter, rect: Rect, color: Color32) {
    let s = Stroke::new(1.3_f32, color);
    let l = rect.left() + 1.0;
    let r = rect.right() - 1.0;
    let t = rect.top() + 2.5;
    let b = rect.bottom() - 1.5;
    let tab_x = l + (r - l) * 0.42;
    let tab_y = t + 2.2;
    let pts = vec![
        pos2(l, b),
        pos2(l, t),
        pos2(tab_x, t),
        pos2(tab_x + 1.8, tab_y),
        pos2(r, tab_y),
        pos2(r, b),
    ];
    p.add(Shape::closed_line(pts, s));
}

pub fn draw_bell_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    let dome_top = center.y - r * 0.85;
    let base_y = center.y + r * 0.42;
    let pts = vec![
        pos2(center.x - r * 0.78, base_y),
        pos2(center.x - r * 0.54, center.y - r * 0.12),
        pos2(center.x - r * 0.34, dome_top + 1.2),
        pos2(center.x, dome_top),
        pos2(center.x + r * 0.34, dome_top + 1.2),
        pos2(center.x + r * 0.54, center.y - r * 0.12),
        pos2(center.x + r * 0.78, base_y),
    ];
    p.add(Shape::closed_line(pts, s));
    p.circle_filled(pos2(center.x, base_y + 2.3), 1.4, color);
}

pub fn draw_gear_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    p.circle_stroke(center, r * 0.46, s);
    p.circle_stroke(center, r * 0.72, Stroke::new(0.6_f32, Color32::TRANSPARENT));
    for i in 0..8 {
        let a = (i as f32) * std::f32::consts::TAU / 8.0;
        let dir = Vec2::new(a.cos(), a.sin());
        p.line_segment(
            [center + dir * (r * 0.58), center + dir * (r * 0.98)],
            Stroke::new(1.8_f32, color),
        );
    }
}

pub fn draw_search_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.5_f32, color);
    let c = center - Vec2::new(1.0, 1.0);
    p.circle_stroke(c, r * 0.62, s);
    let d = Vec2::new(0.71, 0.71);
    p.line_segment([c + d * (r * 0.62), c + d * (r * 1.18)], s);
}

pub fn draw_small_photo_icon(p: &Painter, center: Pos2, color: Color32) {
    let r = Rect::from_center_size(center, Vec2::new(10.0, 8.0));
    p.rect_stroke(r, CornerRadius::same(2), Stroke::new(1.2_f32, color), StrokeKind::Middle);
    p.line_segment(
        [pos2(r.left() + 1.8, r.bottom() - 1.8), pos2(r.center().x, r.top() + 2.6)],
        Stroke::new(1.1_f32, color),
    );
    p.line_segment(
        [pos2(r.center().x, r.top() + 2.6), pos2(r.right() - 1.8, r.bottom() - 1.8)],
        Stroke::new(1.1_f32, color),
    );
}

pub fn draw_large_photo_icon(p: &Painter, center: Pos2, color: Color32) {
    let r = Rect::from_center_size(center, Vec2::new(15.0, 11.5));
    p.rect_stroke(r, CornerRadius::same(2), Stroke::new(1.3_f32, color), StrokeKind::Middle);
    p.line_segment(
        [pos2(r.left() + 2.4, r.bottom() - 2.0), pos2(r.left() + 6.0, r.top() + 3.6)],
        Stroke::new(1.2_f32, color),
    );
    p.line_segment(
        [pos2(r.left() + 6.0, r.top() + 3.6), pos2(r.right() - 2.4, r.bottom() - 2.0)],
        Stroke::new(1.2_f32, color),
    );
}

pub fn draw_check_dot(p: &Painter, center: Pos2, bg: Color32, fg: Color32) {
    p.circle_filled(center, 9.0, bg);
    p.circle_stroke(center, 9.0, Stroke::new(1.0_f32, fg));
    let s = Stroke::new(1.6_f32, fg);
    p.line_segment(
        [center + Vec2::new(-3.6, 0.2), center + Vec2::new(-1.0, 2.8)],
        s,
    );
    p.line_segment(
        [center + Vec2::new(-1.0, 2.8), center + Vec2::new(3.8, -2.5)],
        s,
    );
}

pub fn draw_arrow_left(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.7_f32, color);
    p.line_segment([center + Vec2::new(r, 0.0), center + Vec2::new(-r, 0.0)], s);
    p.line_segment([center + Vec2::new(-r, 0.0), center + Vec2::new(-r * 0.25, -r * 0.72)], s);
    p.line_segment([center + Vec2::new(-r, 0.0), center + Vec2::new(-r * 0.25, r * 0.72)], s);
}

pub fn draw_chevron_left(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.9_f32, color);
    p.line_segment(
        [center + Vec2::new(r * 0.45, -r * 0.85), center + Vec2::new(-r * 0.45, 0.0)],
        s,
    );
    p.line_segment(
        [center + Vec2::new(-r * 0.45, 0.0), center + Vec2::new(r * 0.45, r * 0.85)],
        s,
    );
}

pub fn draw_chevron_right(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.9_f32, color);
    p.line_segment(
        [center + Vec2::new(-r * 0.45, -r * 0.85), center + Vec2::new(r * 0.45, 0.0)],
        s,
    );
    p.line_segment(
        [center + Vec2::new(r * 0.45, 0.0), center + Vec2::new(-r * 0.45, r * 0.85)],
        s,
    );
}

pub fn draw_close_x(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.6_f32, color);
    p.line_segment([center + Vec2::new(-r, -r), center + Vec2::new(r, r)], s);
    p.line_segment([center + Vec2::new(r, -r), center + Vec2::new(-r, r)], s);
}

pub fn draw_avatar_circle(p: &Painter, center: Pos2, r: f32, initial: &str, signed_in: bool) {
    let bg = if signed_in {
        Color32::from_rgb(0, 74, 119)
    } else {
        Color32::from_rgb(60, 64, 67)
    };
    p.circle_filled(center, r, bg);
    p.text(
        center,
        Align2::CENTER_CENTER,
        initial,
        FontId::proportional(r * 0.95),
        Color32::from_rgb(194, 231, 255),
    );
}

pub fn draw_plus_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.8_f32, color);
    p.line_segment([center - Vec2::new(r, 0.0), center + Vec2::new(r, 0.0)], s);
    p.line_segment([center - Vec2::new(0.0, r), center + Vec2::new(0.0, r)], s);
}

pub fn draw_trash_icon(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.4_f32, color);
    // Lid line + small top handle
    let lid_y = center.y - r * 0.45;
    p.line_segment(
        [pos2(center.x - r * 0.78, lid_y), pos2(center.x + r * 0.78, lid_y)],
        s,
    );
    let handle = Rect::from_min_max(
        pos2(center.x - r * 0.28, lid_y - r * 0.34),
        pos2(center.x + r * 0.28, lid_y),
    );
    p.rect_stroke(handle, CornerRadius::same(1), s, StrokeKind::Middle);
    // Bin body
    let body = vec![
        pos2(center.x - r * 0.56, lid_y + r * 0.05),
        pos2(center.x - r * 0.44, center.y + r * 0.80),
        pos2(center.x + r * 0.44, center.y + r * 0.80),
        pos2(center.x + r * 0.56, lid_y + r * 0.05),
    ];
    p.add(Shape::line(body, s));
    // Two subtle inner vertical slats
    let inner_top = lid_y + r * 0.30;
    let inner_bot = center.y + r * 0.58;
    p.line_segment(
        [pos2(center.x - r * 0.18, inner_top), pos2(center.x - r * 0.14, inner_bot)],
        Stroke::new(1.1_f32, color),
    );
    p.line_segment(
        [pos2(center.x + r * 0.18, inner_top), pos2(center.x + r * 0.14, inner_bot)],
        Stroke::new(1.1_f32, color),
    );
}

pub fn draw_cloud_icon(p: &Painter, center: Pos2, color: Color32) {
    let s = Stroke::new(1.45_f32, color);
    let base_y = center.y + 4.2;
    let pts = vec![
        pos2(center.x - 6.2, base_y),
        pos2(center.x - 7.8, base_y - 2.2),
        pos2(center.x - 5.6, base_y - 5.2),
        pos2(center.x - 2.8, base_y - 5.4),
        pos2(center.x - 0.5, base_y - 8.4),
        pos2(center.x + 3.4, base_y - 7.4),
        pos2(center.x + 4.6, base_y - 4.4),
        pos2(center.x + 7.4, base_y - 3.2),
        pos2(center.x + 6.6, base_y),
    ];
    p.add(Shape::closed_line(pts, s));
}

pub fn draw_cloud_upload_icon(p: &Painter, center: Pos2, color: Color32) {
    draw_cloud_icon(p, center, color);
    let s = Stroke::new(1.35_f32, color);
    let tip = pos2(center.x, center.y - 2.2);
    let bot = pos2(center.x, center.y + 2.4);
    p.line_segment([bot, tip], s);
    p.line_segment([tip, tip + Vec2::new(-2.4, 2.4)], s);
    p.line_segment([tip, tip + Vec2::new(2.4, 2.4)], s);
}

pub fn draw_play_circle(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    p.circle_stroke(center, r, s);
    let tri = vec![
        pos2(center.x - r * 0.24, center.y - r * 0.42),
        pos2(center.x + r * 0.48, center.y),
        pos2(center.x - r * 0.24, center.y + r * 0.42),
    ];
    p.add(Shape::convex_polygon(tri, color, Stroke::NONE));
}

/// Pure vector question mark inside a circle (never relies on font glyph alignment).
pub fn draw_help_circle(p: &Painter, center: Pos2, r: f32, color: Color32) {
    let s = Stroke::new(1.35_f32, color);
    p.circle_stroke(center, r, s);
    let pts = vec![
        pos2(center.x - r * 0.28, center.y - r * 0.26),
        pos2(center.x - r * 0.16, center.y - r * 0.48),
        pos2(center.x + r * 0.18, center.y - r * 0.48),
        pos2(center.x + r * 0.28, center.y - r * 0.24),
        pos2(center.x + r * 0.08, center.y - r * 0.04),
        pos2(center.x, center.y + r * 0.16),
    ];
    p.add(Shape::line(pts, Stroke::new(1.35_f32, color)));
    p.circle_filled(pos2(center.x, center.y + r * 0.44), 1.05, color);
}

pub fn draw_device_icon(p: &Painter, rect: Rect, color: Color32) {
    let s = Stroke::new(1.3_f32, color);
    let r = Rect::from_center_size(rect.center(), Vec2::new(10.0, 13.5));
    p.rect_stroke(r, CornerRadius::same(2), s, StrokeKind::Middle);
    p.circle_filled(pos2(r.center().x, r.bottom() - 2.3), 1.0, color);
}
