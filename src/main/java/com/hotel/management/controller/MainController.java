package com.hotel.management.controller;

import com.hotel.management.service.SupabaseService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Controller
public class MainController {
    private final SupabaseService supabase;

    public MainController(SupabaseService supabase) {
        this.supabase = supabase;
    }

    private boolean isLoggedIn(HttpSession session) {
        return session.getAttribute("user_id") != null;
    }

    private boolean isAdmin(HttpSession session) {
        return "admin".equals(session.getAttribute("role"));
    }

    private void sortRoomsNumerically(List<Map<String, Object>> rooms) {
        if (rooms == null) return;
        rooms.sort((a, b) -> {
            String sa = a.get("room_number") != null ? String.valueOf(a.get("room_number")).trim() : "";
            String sb = b.get("room_number") != null ? String.valueOf(b.get("room_number")).trim() : "";
            Integer na = parseLeadingInt(sa);
            Integer nb = parseLeadingInt(sb);
            if (na != null && nb != null) {
                int cmp = Integer.compare(na, nb);
                if (cmp != 0) return cmp;
            } else if (na != null) {
                return -1;
            } else if (nb != null) {
                return 1;
            }
            return sa.compareToIgnoreCase(sb);
        });
    }

    private static Integer parseLeadingInt(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @GetMapping("/")
    public String index(HttpSession session) {
        return "index";
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!"admin".equals(session.getAttribute("role"))) return "redirect:/";
        
        try {
            List<Map<String, Object>> rooms = supabase.select("rooms", null, null, false);
            int availableRooms = 0;
            int bookedRooms = 0;
            for (Map<String, Object> room : rooms) {
                if ("Available".equals(room.get("status"))) availableRooms++;
                else if ("Booked".equals(room.get("status"))) bookedRooms++;
            }
            
            List<Map<String, Object>> bookings = supabase.select("bookings", null, null, false);
            List<Map<String, Object>> complaints = supabase.select("complaints", Map.of("status", "Pending"), null, false);
            
            model.addAttribute("total_rooms", rooms != null ? rooms.size() : 0);
            model.addAttribute("available_rooms", availableRooms);
            model.addAttribute("booked_rooms", bookedRooms);
            model.addAttribute("total_bookings", bookings != null ? bookings.size() : 0);
            model.addAttribute("pending_complaints", complaints != null ? complaints.size() : 0);
            return "dashboard";
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to load the dashboard. Please try again.");
            return "redirect:/";
        }
    }

    // --- Room Management ---
    @GetMapping("/rooms")
    public String rooms(Model model) {
        try {
            List<Map<String, Object>> rooms = new ArrayList<>(supabase.select("rooms", null, null, false));
            sortRoomsNumerically(rooms);
            model.addAttribute("rooms", rooms);
        } catch (Exception e) {
            model.addAttribute("rooms", List.of());
            model.addAttribute("danger", "Unable to load rooms. Please check the database connection and try again.");
        }
        return "rooms";
    }

    @GetMapping("/seed_rooms")
    public String seedRooms(HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/rooms";
        try {
            int added = 0;
            for (int i = 1; i <= 20; i++) {
                String roomNum = String.valueOf(i);
                List<Map<String, Object>> existing = supabase.select("rooms", Map.of("room_number", roomNum), null, false);
                if (existing == null || existing.isEmpty()) {
                    String type = (i <= 5) ? "Single" : (i <= 10) ? "Double" : (i <= 16) ? "Deluxe" : "Suite";
                    double price = (i <= 5) ? 2500.0 : (i <= 10) ? 4500.0 : (i <= 16) ? 7500.0 : 15000.0;
                    Map<String, Object> room = new HashMap<>();
                    room.put("room_number", roomNum);
                    room.put("room_type", type);
                    room.put("price", price);
                    room.put("status", "Available");
                    supabase.insert("rooms", room);
                    added++;
                }
            }
            redirect.addFlashAttribute("success", added > 0
                ? "Successfully added " + added + " rooms (No. 1 to 20)!"
                : "Rooms No. 1 to 20 already exist in the system!");
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to seed rooms right now. Please try again.");
        }
        return "redirect:/rooms";
    }

    @GetMapping("/add_room")
    public String addRoomPage(HttpSession session) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/";
        return "add_room";
    }

    @PostMapping("/add_room")
    public String addRoom(@RequestParam String room_number, @RequestParam String room_type, 
                          @RequestParam double price, HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/";
        try {
            room_number = room_number == null ? "" : room_number.trim();
            if (room_number.isBlank() || room_number.length() > 20 || !List.of("Single", "Double", "Deluxe", "Suite").contains(room_type)
                || !Double.isFinite(price) || price <= 0) {
                redirect.addFlashAttribute("danger", "Enter a valid room number, room type, and positive nightly price.");
                return "redirect:/add_room";
            }
            List<Map<String, Object>> existing = supabase.select("rooms", Map.of("room_number", room_number), null, false);
            if (existing != null && !existing.isEmpty()) {
                redirect.addFlashAttribute("danger", "Room number already exists!");
                return "redirect:/add_room";
            }
            Map<String, Object> newRoom = new HashMap<>();
            newRoom.put("room_number", room_number);
            newRoom.put("room_type", room_type);
            newRoom.put("price", price);
            newRoom.put("status", "Available");
            supabase.insert("rooms", newRoom);
            redirect.addFlashAttribute("success", "Room added successfully!");
            return "redirect:/rooms";
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to add the room. Check the room details and try again.");
            return "redirect:/add_room";
        }
    }

    @GetMapping("/edit_room/{id}")
    public String editRoomPage(@PathVariable int id, HttpSession session, Model model, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/";
        try {
            List<Map<String, Object>> rooms = supabase.select("rooms", Map.of("id", String.valueOf(id)), null, false);
            if (rooms == null || rooms.isEmpty()) {
                redirect.addFlashAttribute("danger", "Room not found!");
                return "redirect:/rooms";
            }
            model.addAttribute("room", rooms.get(0));
            return "edit_room";
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to load this room. Please try again.");
            return "redirect:/rooms";
        }
    }

    @PostMapping("/edit_room/{id}")
    public String editRoom(@PathVariable int id, @RequestParam String room_number, @RequestParam String room_type, 
                           @RequestParam double price, @RequestParam String status, 
                           HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/";
        try {
            room_number = room_number == null ? "" : room_number.trim();
            if (room_number.isBlank() || room_number.length() > 20 || !List.of("Single", "Double", "Deluxe", "Suite").contains(room_type)
                || !List.of("Available", "Booked", "Maintenance").contains(status)
                || !Double.isFinite(price) || price <= 0) {
                redirect.addFlashAttribute("danger", "Enter valid room details and a positive nightly price.");
                return "redirect:/edit_room/" + id;
            }
            List<Map<String, Object>> duplicates = supabase.select("rooms", Map.of("room_number", room_number), null, false);
            if (duplicates != null && duplicates.stream().anyMatch(room -> !String.valueOf(room.get("id")).equals(String.valueOf(id)))) {
                redirect.addFlashAttribute("danger", "Room number already exists!");
                return "redirect:/edit_room/" + id;
            }
            if ("Available".equals(status)) {
                List<Map<String, Object>> activeBookings = supabase.select("bookings",
                    Map.of("room_id", String.valueOf(id), "status", "Active"), null, false);
                if (activeBookings != null && !activeBookings.isEmpty()) {
                    redirect.addFlashAttribute("danger", "A room with an active booking cannot be marked available.");
                    return "redirect:/edit_room/" + id;
                }
            }
            Map<String, Object> updateData = new HashMap<>();
            updateData.put("room_number", room_number);
            updateData.put("room_type", room_type);
            updateData.put("price", price);
            updateData.put("status", status);
            supabase.update("rooms", "id", id, updateData);
            redirect.addFlashAttribute("success", "Room updated successfully!");
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to update the room. Please try again.");
        }
        return "redirect:/rooms";
    }

    @PostMapping("/delete_room/{id}")
    public String deleteRoom(@PathVariable int id, HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) return "redirect:/";
        try {
            Map<String, String> query = new HashMap<>();
            query.put("room_id", String.valueOf(id));
            query.put("status", "Active");
            List<Map<String, Object>> activeBookings = supabase.select("bookings", query, null, false);
            
            if (activeBookings != null && !activeBookings.isEmpty()) {
                redirect.addFlashAttribute("danger", "Cannot delete room with active bookings!");
            } else {
                supabase.delete("rooms", "id", id);
                redirect.addFlashAttribute("success", "Room deleted successfully!");
            }
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to delete the room. Please try again.");
        }
        return "redirect:/rooms";
    }

    // --- Booking Management ---
    @GetMapping("/bookings")
    public String bookings(HttpSession session, Model model) {
        if (!isLoggedIn(session)) return "redirect:/login";
        List<Map<String, Object>> filtered = new ArrayList<>();
        String role = (String) session.getAttribute("role");
        String email = (String) session.getAttribute("email");
        try {
            List<Map<String, Object>> bookings = supabase.selectProjection("bookings", "*,rooms(*)", null, "check_in", true);
            if (bookings != null) {
                for (Map<String, Object> b : bookings) {
                    if ("admin".equals(role)) {
                        filtered.add(b);
                    } else {
                        String bEmail = b.get("email") != null ? String.valueOf(b.get("email")).trim() : "";
                        boolean emailMatches = email != null && !email.isBlank() && email.trim().equalsIgnoreCase(bEmail);
                        if (emailMatches) filtered.add(b);
                    }
                }
            }
        } catch (Exception e) {
            model.addAttribute("danger", "Unable to load booking history. Please try again.");
        }
        model.addAttribute("bookings", filtered);
        return "bookings";
    }

    @GetMapping("/book_room")
    public String bookRoomPage(@RequestParam(required = false) Integer room_id, HttpSession session, Model model) {
        if (!isLoggedIn(session)) return "redirect:/login";
        Map<String, Object> userInfo = new HashMap<>();
        try {
            List<Map<String, Object>> availableRooms = new ArrayList<>(supabase.select("rooms", Map.of("status", "Available"), null, false));
            sortRoomsNumerically(availableRooms);
            model.addAttribute("available_rooms", availableRooms);
            List<Map<String, Object>> users = supabase.select("users", Map.of("id", String.valueOf(session.getAttribute("user_id"))), null, false);
            if (users != null && !users.isEmpty()) userInfo = users.get(0);
        } catch (Exception e) {
            model.addAttribute("available_rooms", List.of());
            model.addAttribute("danger", "Unable to load available rooms. Please try again.");
        }
        if (userInfo.isEmpty()) {
            userInfo.put("username", session.getAttribute("username"));
            userInfo.put("email", session.getAttribute("email"));
        }
        model.addAttribute("user_info", userInfo);
        model.addAttribute("selected_room_id", room_id);
        return "book_room";
    }

    @PostMapping("/book_room")
    public String bookRoom(@RequestParam int room_id, @RequestParam String customer_name,
                           @RequestParam String phone, @RequestParam String email,
                           @RequestParam String check_in, @RequestParam String check_out,
                           HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        boolean roomClaimed = false;
        try {
            LocalDate inDate = LocalDate.parse(check_in);
            LocalDate outDate = LocalDate.parse(check_out);
            
            if (inDate.isBefore(LocalDate.now()) || !outDate.isAfter(inDate)) {
                redirect.addFlashAttribute("danger", "Choose a check-in date today or later and a checkout after check-in.");
                return "redirect:/book_room";
            }
            
            long days = ChronoUnit.DAYS.between(inDate, outDate);
            
            List<Map<String, Object>> rooms = supabase.select("rooms", Map.of("id", String.valueOf(room_id)), null, false);
            if (rooms == null || rooms.isEmpty()) {
                redirect.addFlashAttribute("danger", "Invalid room.");
                return "redirect:/book_room";
            }

            Map<String, Object> room = rooms.get(0);
            if (!"Available".equals(room.get("status"))) {
                redirect.addFlashAttribute("danger", "That room is no longer available. Please choose another room.");
                return "redirect:/book_room";
            }
            List<Map<String, Object>> activeBookings = supabase.select("bookings",
                Map.of("room_id", String.valueOf(room_id), "status", "Active"), null, false);
            if (activeBookings != null && !activeBookings.isEmpty()) {
                redirect.addFlashAttribute("danger", "That room already has an active reservation.");
                return "redirect:/book_room";
            }
            
            double price = Double.parseDouble(room.get("price").toString());
            if (!Double.isFinite(price) || price <= 0) {
                redirect.addFlashAttribute("danger", "This room does not have a valid nightly price.");
                return "redirect:/book_room";
            }
            double totalPrice = days * price;
            
            String role = (String) session.getAttribute("role");
            String sessionUsername = (String) session.getAttribute("username");
            String sessionEmail = (String) session.getAttribute("email");
            
            // For customers, ensure booking is strictly bound to their authenticated account
            if (!"admin".equals(role)) {
                if (sessionUsername == null || sessionUsername.isBlank() || sessionEmail == null || sessionEmail.isBlank()) {
                    redirect.addFlashAttribute("danger", "Your account details are incomplete. Please sign in again or contact support.");
                    return "redirect:/book_room";
                }
                customer_name = sessionUsername.trim();
                email = sessionEmail.trim().toLowerCase(Locale.ROOT);
            }
            if (customer_name == null || customer_name.isBlank() || phone == null || phone.isBlank()
                || email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                redirect.addFlashAttribute("danger", "Enter a name, phone number, and valid email address.");
                return "redirect:/book_room";
            }
            
            Map<String, Object> booking = new HashMap<>();
            String bookingEmail = email;
            booking.put("room_id", room_id);
            booking.put("customer_name", customer_name);
            booking.put("phone", phone);
            booking.put("email", email);
            booking.put("check_in", check_in);
            booking.put("check_out", check_out);
            booking.put("total_price", totalPrice);
            booking.put("status", "Active");
            
            roomClaimed = supabase.updateWhere("rooms",
                Map.of("id", String.valueOf(room_id), "status", "Available"), Map.of("status", "Booked"));
            if (!roomClaimed) {
                redirect.addFlashAttribute("danger", "That room was just reserved. Please choose another room.");
                return "redirect:/book_room";
            }
            try {
                supabase.insert("bookings", booking);
                roomClaimed = false;
            } catch (Exception insertError) {
                boolean savedDespiteError;
                try {
                    List<Map<String, Object>> persistedBookings = supabase.select("bookings",
                        Map.of("room_id", String.valueOf(room_id), "status", "Active"), null, false);
                    savedDespiteError = persistedBookings.stream().anyMatch(existing ->
                        check_in.equals(String.valueOf(existing.get("check_in")))
                            && check_out.equals(String.valueOf(existing.get("check_out")))
                            && bookingEmail.equalsIgnoreCase(String.valueOf(existing.get("email"))));
                } catch (Exception reconciliationError) {
                    // The insert outcome is uncertain. Keep the room reserved to prevent a duplicate booking.
                    roomClaimed = false;
                    throw insertError;
                }
                if (savedDespiteError) {
                    roomClaimed = false;
                    redirect.addFlashAttribute("success", String.format("Room booked successfully! Total price: Rs.%.2f", totalPrice));
                    return "redirect:/bookings";
                }
                try {
                    supabase.updateWhere("rooms", Map.of("id", String.valueOf(room_id), "status", "Booked"),
                        Map.of("status", "Available"));
                } finally {
                    roomClaimed = false;
                }
                throw insertError;
            }
            
            redirect.addFlashAttribute("success", String.format("Room booked successfully! Total price: Rs.%.2f", totalPrice));
            return "redirect:/bookings";
        } catch (Exception e) {
            if (roomClaimed) {
                try {
                    supabase.updateWhere("rooms", Map.of("id", String.valueOf(room_id), "status", "Booked"),
                        Map.of("status", "Available"));
                } catch (Exception ignored) {
                    // Keep the booking error visible; the room can be reconciled by an administrator.
                }
            }
            redirect.addFlashAttribute("danger", "Unable to complete the reservation. Please try again.");
            return "redirect:/book_room";
        }
    }

    @PostMapping("/cancel_booking/{id}")
    public String cancelBooking(@PathVariable int id, HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        try {
            List<Map<String, Object>> bookings = supabase.select("bookings", Map.of("id", String.valueOf(id)), null, false);
            if (bookings != null && !bookings.isEmpty()) {
                Map<String, Object> booking = bookings.get(0);
                
                String role = (String) session.getAttribute("role");
                String email = (String) session.getAttribute("email");
                
                boolean canCancel = false;
                if ("admin".equals(role)) {
                    canCancel = true;
                } else {
                    String bEmail = booking.get("email") != null ? String.valueOf(booking.get("email")).trim() : "";
                    if (email != null && !email.isBlank() && email.trim().equalsIgnoreCase(bEmail)) {
                        canCancel = true;
                    }
                }
                
                if (!canCancel) {
                    redirect.addFlashAttribute("danger", "You are not authorized to cancel this booking!");
                    return "redirect:/bookings";
                }
                
                if ("Active".equals(booking.get("status"))) {
                    boolean cancelled = supabase.updateWhere("bookings",
                        Map.of("id", String.valueOf(id), "status", "Active"), Map.of("status", "Cancelled"));
                    if (!cancelled) {
                        redirect.addFlashAttribute("danger", "This booking is already cancelled.");
                        return "redirect:/bookings";
                    }
                    String roomId = String.valueOf(booking.get("room_id"));
                    List<Map<String, Object>> remainingBookings = supabase.select("bookings",
                        Map.of("room_id", roomId, "status", "Active"), null, false);
                    if (remainingBookings == null || remainingBookings.isEmpty()) {
                        supabase.updateWhere("rooms", Map.of("id", roomId, "status", "Booked"),
                            Map.of("status", "Available"));
                    }
                    redirect.addFlashAttribute("success", "Booking cancelled successfully!");
                } else {
                    redirect.addFlashAttribute("danger", "This booking is already cancelled.");
                }
            } else {
                redirect.addFlashAttribute("danger", "Booking not found.");
            }
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to cancel this booking. Please try again.");
        }
        return "redirect:/bookings";
    }

    // --- Complaint Management ---
    @GetMapping("/complaints")
    public String complaints(HttpSession session, Model model) {
        if (!isLoggedIn(session)) return "redirect:/login";
        try {
            List<Map<String, Object>> allComplaints = supabase.select("complaints", null, "created_at", true);
            if (isAdmin(session)) {
                model.addAttribute("complaints", allComplaints);
            } else {
                String sessionUsername = session.getAttribute("username") != null
                    ? String.valueOf(session.getAttribute("username")).trim() : "";
                List<Map<String, Object>> userComplaints = new ArrayList<>();
                if (allComplaints != null) {
                    for (Map<String, Object> c : allComplaints) {
                        String cName = c.get("customer_name") != null
                            ? String.valueOf(c.get("customer_name")).trim() : "";
                        if (!sessionUsername.isEmpty() && sessionUsername.equalsIgnoreCase(cName)) {
                            userComplaints.add(c);
                        }
                    }
                }
                model.addAttribute("complaints", userComplaints);
            }
        } catch (Exception e) {
            model.addAttribute("complaints", List.of());
            model.addAttribute("danger", "Unable to load complaints right now. Please try again.");
        }
        return "complaints";
    }

    @GetMapping("/add_complaint")
    public String addComplaintPage(HttpSession session, Model model) {
        if (!isLoggedIn(session)) return "redirect:/login";
        try {
            List<Map<String, Object>> rooms = new ArrayList<>(supabase.select("rooms", null, null, false));
            sortRoomsNumerically(rooms);
            model.addAttribute("rooms", rooms);
        } catch (Exception e) {
            model.addAttribute("rooms", List.of());
        }
        return "add_complaint";
    }

    @PostMapping("/add_complaint")
    public String addComplaint(@RequestParam String customer_name, @RequestParam String room_number,
                               @RequestParam String complaint, HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        try {
            Map<String, Object> data = new HashMap<>();
            if (!isAdmin(session)) {
                Object username = session.getAttribute("username");
                customer_name = username == null ? "" : String.valueOf(username);
            }
            customer_name = customer_name == null ? "" : customer_name.trim();
            room_number = room_number == null ? "" : room_number.trim();
            complaint = complaint == null ? "" : complaint.trim();
            if (customer_name.isBlank() || room_number.isBlank() || room_number.length() > 20
                || complaint.isBlank() || complaint.length() > 5000) {
                redirect.addFlashAttribute("danger", "Enter your name, room number, and a complaint under 5,000 characters.");
                return "redirect:/add_complaint";
            }
            data.put("customer_name", customer_name);
            data.put("room_number", room_number);
            data.put("complaint", complaint);
            data.put("status", "Pending");
            supabase.insert("complaints", data);
            redirect.addFlashAttribute("success", "Complaint submitted successfully! You can track its status below.");
            return "redirect:/complaints";
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to submit your request. Please try again.");
            return "redirect:/add_complaint";
        }
    }

    @PostMapping("/update_complaint/{id}")
    public String updateComplaint(@PathVariable int id, @RequestParam String status, 
                                  HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        if (!isAdmin(session)) {
            redirect.addFlashAttribute("danger", "Only administrators can change complaint status.");
            return "redirect:/complaints";
        }
        if (!List.of("Pending", "In Progress", "Resolved").contains(status)) {
            redirect.addFlashAttribute("danger", "Choose a valid request status.");
            return "redirect:/complaints";
        }
        try {
            supabase.update("complaints", "id", id, Map.of("status", status));
            redirect.addFlashAttribute("success", "Complaint status updated!");
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to update the request. Please try again.");
        }
        return "redirect:/complaints";
    }

    @PostMapping("/delete_complaint/{id}")
    public String deleteComplaint(@PathVariable int id, HttpSession session, RedirectAttributes redirect) {
        if (!isLoggedIn(session)) return "redirect:/login";
        try {
            List<Map<String, Object>> records = supabase.select("complaints", Map.of("id", String.valueOf(id)), null, false);
            if (records == null || records.isEmpty()) {
                redirect.addFlashAttribute("danger", "Complaint not found.");
                return "redirect:/complaints";
            }
            Map<String, Object> record = records.get(0);
            String owner = record.get("customer_name") != null ? String.valueOf(record.get("customer_name")).trim() : "";
            String sessionUser = session.getAttribute("username") != null ? String.valueOf(session.getAttribute("username")).trim() : "";
            if (!isAdmin(session) && !owner.equalsIgnoreCase(sessionUser)) {
                redirect.addFlashAttribute("danger", "You are not authorized to remove this complaint.");
                return "redirect:/complaints";
            }
            supabase.delete("complaints", "id", id);
            redirect.addFlashAttribute("success", isAdmin(session) ? "Complaint deleted." : "Complaint withdrawn.");
        } catch (Exception e) {
            redirect.addFlashAttribute("danger", "Unable to remove this complaint. Please try again.");
        }
        return "redirect:/complaints";
    }
}
