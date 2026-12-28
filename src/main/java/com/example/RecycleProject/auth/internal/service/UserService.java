package com.example.RecycleProject.auth.internal.service;

import com.example.RecycleProject.region.RegionLinkPort;
import com.example.RecycleProject.auth.internal.dto.JoinRequest;
import com.example.RecycleProject.auth.internal.dto.LoginRequest;
import com.example.RecycleProject.region.RegionDTO;
import com.example.RecycleProject.auth.internal.repository.UserRepository;
import com.example.RecycleProject.region.Region;
import com.example.RecycleProject.auth.Role;
import com.example.RecycleProject.auth.User;
import com.example.RecycleProject.auth.internal.exception.DuplicateEmailException;
import com.example.RecycleProject.auth.internal.exception.InvalidCredentialsException;
import com.example.RecycleProject.auth.UserNotFoundException;
import com.example.RecycleProject.auth.UserQueryPort;
import com.example.RecycleProject.company.CompanyQueryPort;
import com.example.RecycleProject.company.CompanyView;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@Transactional(readOnly = true) // 조회 최적화
@RequiredArgsConstructor
public class UserService implements UserQueryPort {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    private final RegionLinkPort regionLinkPort;
    private final CompanyQueryPort companyQueryPort;

    // 회원가입 (쓰기 트랜잭션)
    /*
     이떄 암호를 평문으로 하면 위험하기 떄문에 비밀번호는 암호화
     해서 저장하자(리팩토링)
     */
    @Transactional
    public Long join(JoinRequest dto) {
        validateDuplicate(dto.getEmail());

        User user = dto.toEntity();
        // 가입 시 기본 권한 설정 (예: USER)
        if (user.getRole() == null) {
            user.setRole(Role.USER);
        }

        user.setPassword(passwordEncoder.encode(user.getPassword())); // BCrypt 저장
        return userRepository.save(user).getId();
    }

    // 로그인
    /*
        로그인을 실패하면 exception을 터트리고 성공시 User 객체를 반환한다.
       중요: 암호화된 비밀번호는 matches 메서드로 비교해야 합니다.

     */
    public User login(LoginRequest request) {
        // 없는 이메일·틀린 비밀번호를 같은 401 메시지로 응답해 가입 여부를 노출하지 않는다
        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(InvalidCredentialsException::new);

        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new InvalidCredentialsException();
        }
        return user;
    }

    // 중복이면 예외로 막기 (409)
    private void validateDuplicate(String email) {
        if (userRepository.existsByEmail(email)) {
            throw new DuplicateEmailException();
        }
    }

    // 회원 전체 조회
    public List<User> findMembers() {
        return userRepository.findAll();
    }

    // 회원 단건 조회
    public User findOne(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("해당 유저가 없습니다. id=" + userId));
    }

    @Override
    public Optional<User> findUser(Long userId) {
        return userRepository.findById(userId);
    }

    @Override
    public Map<Long, String> findNames(Collection<Long> userIds) {
        Map<Long, String> names = new HashMap<>();
        if (userIds.isEmpty()) return names;
        userRepository.findAllById(userIds).forEach(u -> names.put(u.getId(), u.getName()));
        return names;
    }

    @Override
    public Long scaleSystemUserId() {
        return userRepository.findByEmail("system-scale")
                .orElseThrow(() -> new IllegalStateException("system-scale 계정이 없습니다 (Flyway V6)")).getId();
    }

    /** 소속 사업장 (로그인 응답용). 없으면 empty. */
    public Optional<CompanyView> findCompany(User user) {
        return companyQueryPort.findCompany(user.getCompanyId());
    }

    @Transactional
    public void updateMyRegion(Long userId, RegionDTO dto) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을수 없습니다."));

        // regionId 가 오면 기존 지역을 PK 로 직접 링크 → 중복 region 행 생성 방지.
        // (과거: city+district 만 보내고 dong=NULL 이라 매번 새 region 이 생성되던 버그)
        Region region = (dto.getRegionId() != null)
                ? regionLinkPort.getById(dto.getRegionId())
                : regionLinkPort.getOrCreateRegion(dto);

        user.updateRegion(region);

    }

}
